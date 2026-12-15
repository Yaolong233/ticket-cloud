package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.model.TicketOrderItem;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.booking.service.TicketUserQuotaService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.cache.RedisSeatMapCache;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.ContiguousSeatSelector;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.messaging.service.OutboxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/** 统一建单事务服务，供手动选座、自动连座以及后续 M3 候补撮合共用。 */
@Service
public class OrderCreationService {

    /** 自动连座在加锁复核阶段遭遇并发抢座时抛出的内部可重试异常（触发事务回滚并在新快照重选）。 */
    static class AutoSelectSeatContentionException extends RuntimeException {
        AutoSelectSeatContentionException() {
            super("自动连座候选座位已被并发抢占");
        }
    }

    private final TicketSessionService ticketSessionService;
    private final TicketShowService ticketShowService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final TicketOrderService ticketOrderService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final ContiguousSeatSelector contiguousSeatSelector;
    private final DatabaseTimeService databaseTimeService;
    private final RedisSeatMapCache redisSeatMapCache;
    private final OutboxService outboxService;

    public OrderCreationService(
            TicketSessionService ticketSessionService,
            TicketShowService ticketShowService,
            TicketUserQuotaService ticketUserQuotaService,
            TicketOrderService ticketOrderService,
            TicketSessionSeatService ticketSessionSeatService,
            ContiguousSeatSelector contiguousSeatSelector,
            DatabaseTimeService databaseTimeService,
            RedisSeatMapCache redisSeatMapCache,
            OutboxService outboxService) {
        this.ticketSessionService = ticketSessionService;
        this.ticketShowService = ticketShowService;
        this.ticketUserQuotaService = ticketUserQuotaService;
        this.ticketOrderService = ticketOrderService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.contiguousSeatSelector = contiguousSeatSelector;
        this.databaseTimeService = databaseTimeService;
        this.redisSeatMapCache = redisSeatMapCache;
        this.outboxService = outboxService;
    }

    /** 在事务内创建手动选座订单并占用对应座位。 */
    @Transactional
    public OrderPlacementResult createManualOrder(
            Long userId, Long sessionId, List<Long> sortedSeatIds, String idempotencyKey, String requestHash) {
        TicketSession session = ticketSessionService.findByIdForShare(sessionId);
        if (session == null) {
            return null;
        }
        OrderPlacementResult existing = checkExistingIdempotentOrder(userId, idempotencyKey, requestHash);
        if (existing != null) {
            return existing;
        }
        LocalDateTime now = validateSaleEligibility(session);

        ticketUserQuotaService.holdQuota(userId, sessionId, sortedSeatIds.size(), session.getMaxBuyLimit());

        List<TicketSessionSeat> lockedSeats = new ArrayList<>(sortedSeatIds.size());
        for (Long seatId : sortedSeatIds) {
            TicketSessionSeat seat = ticketSessionSeatService.findByIdForUpdate(seatId);
            if (seat == null) {
                throw new IllegalArgumentException("座位不存在");
            }
            if (!Objects.equals(seat.getSessionId(), sessionId)) {
                throw new IllegalArgumentException("所选座位不属于当前场次");
            }
            if (!"AVAILABLE".equals(seat.getStatus())) {
                throw new BusinessConflictException("所选座位已不可购买", ErrorCode.SEAT_UNAVAILABLE);
            }
            lockedSeats.add(seat);
        }

        return persistOrderAndHoldSeats(session, userId, lockedSeats, idempotencyKey, requestHash, now);
    }

    /** 在事务内执行自动连座选择、按主键升序加锁复核并建单。 */
    @Transactional
    public OrderPlacementResult createAutoOrder(
            Long userId, Long sessionId, String normalizedZoneCode, int count, String idempotencyKey, String requestHash) {
        TicketSession session = ticketSessionService.findByIdForShare(sessionId);
        if (session == null) {
            return null;
        }
        OrderPlacementResult existing = checkExistingIdempotentOrder(userId, idempotencyKey, requestHash);
        if (existing != null) {
            return existing;
        }
        LocalDateTime now = validateSaleEligibility(session);

        if (!ticketSessionSeatService.existsZoneInSession(sessionId, normalizedZoneCode)) {
            throw new IllegalArgumentException("当前场次不存在指定区域");
        }

        ticketUserQuotaService.holdQuota(userId, sessionId, count, session.getMaxBuyLimit());

        List<TicketSessionSeat> zoneSeats =
                ticketSessionSeatService.findBySessionIdAndZoneCodeOrdered(sessionId, normalizedZoneCode);
        List<TicketSessionSeat> candidates = contiguousSeatSelector.select(zoneSeats, count);
        if (candidates.isEmpty()) {
            throw new BusinessConflictException("所选区域无足够连续座位", ErrorCode.SEAT_UNAVAILABLE);
        }

        List<Long> sortedSeatIds = candidates.stream()
                .map(TicketSessionSeat::getId)
                .sorted()
                .toList();

        List<TicketSessionSeat> lockedSeats = new ArrayList<>(sortedSeatIds.size());
        for (Long seatId : sortedSeatIds) {
            TicketSessionSeat seat = ticketSessionSeatService.findByIdForUpdate(seatId);
            if (seat == null || !Objects.equals(seat.getSessionId(), sessionId) || !"AVAILABLE".equals(seat.getStatus())) {
                throw new AutoSelectSeatContentionException();
            }
            lockedSeats.add(seat);
        }

        return persistOrderAndHoldSeats(session, userId, lockedSeats, idempotencyKey, requestHash, now);
    }

    /** 在候补撮合的外层事务内复用建单流程，内部幂等键固定为 wait:{waitlistId}。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TicketOrder createOrderForWaitlistInTransaction(
            TicketSession session,
            Long userId,
            List<TicketSessionSeat> lockedSeats,
            Long waitlistId,
            LocalDateTime now) {
        String internalKey = "wait:" + waitlistId;
        String requestHash = sha256Hex("mode=WAITLIST_FULFILL&waitlistId=" + waitlistId + "&sessionId=" + session.getId());
        ticketUserQuotaService.holdQuota(userId, session.getId(), lockedSeats.size(), session.getMaxBuyLimit());
        OrderPlacementResult result = persistOrderAndHoldSeats(session, userId, lockedSeats, internalKey, requestHash, now);
        return result.order();
    }

    private String sha256Hex(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法生成内部建单摘要", e);
        }
    }

    private OrderPlacementResult checkExistingIdempotentOrder(
            Long userId, String idempotencyKey, String requestHash) {
        // 使用无锁查询避免对不存在的 (user_id, idempotency_key) 施加 InnoDB Gap Lock 导致跨用户死锁；
        // 并发同键重入由外层 ticket_order 唯一约束与 DuplicateKeyException 兜底保证幂等。
        TicketOrder existingOrder = ticketOrderService.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existingOrder == null) {
            return null;
        }
        if (!existingOrder.getRequestHash().equals(requestHash)) {
            throw new BusinessConflictException("同一个幂等键不能用于不同的购买内容", ErrorCode.IDEMPOTENCY_CONFLICT);
        }
        return new OrderPlacementResult(existingOrder, false);
    }

    private LocalDateTime validateSaleEligibility(TicketSession session) {
        if (!"PUBLISHED".equals(session.getStatus())) {
            throw new BusinessConflictException("当前场次不允许下单", ErrorCode.SALE_UNAVAILABLE);
        }
        LocalDateTime now = databaseTimeService.currentUtcTime();
        if (now.isBefore(session.getSaleStartTime()) || !now.isBefore(session.getSaleEndTime())) {
            throw new BusinessConflictException("当前不在售票时间内", ErrorCode.SALE_UNAVAILABLE);
        }
        return now;
    }

    private OrderPlacementResult persistOrderAndHoldSeats(
            TicketSession session,
            Long userId,
            List<TicketSessionSeat> lockedSeats,
            String idempotencyKey,
            String requestHash,
            LocalDateTime now) {
        LocalDateTime expireTime = now.plusMinutes(15);
        if (expireTime.isAfter(session.getStartTime())) {
            expireTime = session.getStartTime();
        }

        BigDecimal totalAmount = BigDecimal.ZERO;
        for (TicketSessionSeat seat : lockedSeats) {
            totalAmount = totalAmount.add(seat.getPrice());
        }

        TicketShow show = ticketShowService.findById(session.getShowId());
        if (show == null) {
            throw new IllegalStateException("场次关联的演出不存在");
        }

        TicketOrder order = new TicketOrder();
        order.setUserId(userId);
        order.setSessionId(session.getId());
        order.setStatus("PENDING_PAYMENT");
        order.setSeatCount(lockedSeats.size());
        order.setTotalAmount(totalAmount);
        order.setExpireTime(expireTime);
        order.setIdempotencyKey(idempotencyKey);
        order.setRequestHash(requestHash);
        order.setShowTitle(show.getTitle());
        order.setVenueName(session.getVenueName());
        order.setSessionStartTime(session.getStartTime());

        List<TicketOrderItem> items = new ArrayList<>(lockedSeats.size());
        for (TicketSessionSeat seat : lockedSeats) {
            TicketOrderItem item = new TicketOrderItem();
            item.setSessionSeatId(seat.getId());
            item.setSeatLabel(seat.getSeatLabel());
            item.setDealPrice(seat.getPrice());
            items.add(item);
        }

        Long orderId = ticketOrderService.createOrder(order, items);
        for (TicketSessionSeat seat : lockedSeats) {
            ticketSessionSeatService.holdAvailableSeat(seat.getId(), orderId, order.getExpireTime());
        }
        outboxService.recordOrderExpiryDue(orderId, order.getExpireTime());
        redisSeatMapCache.evictAvailabilityAfterCommit(session.getId());
        return new OrderPlacementResult(order, true);
    }
}
