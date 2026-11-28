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
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 在同一事务内校验购买条件、保存订单并占用座位。 */
@Service
public class ManualOrderCreationService {
    private final TicketSessionService ticketSessionService;
    private final TicketShowService ticketShowService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final TicketOrderService ticketOrderService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final DatabaseTimeService databaseTimeService;

    /** 注入ManualOrderCreationService执行业务所需的依赖。 */
    public ManualOrderCreationService(
            TicketSessionSeatService ticketSessionSeatService,
            TicketOrderService ticketOrderService,
            TicketUserQuotaService ticketUserQuotaService,
            TicketShowService ticketShowService,
            TicketSessionService ticketSessionService,
            DatabaseTimeService databaseTimeService) {
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.ticketOrderService = ticketOrderService;
        this.ticketUserQuotaService = ticketUserQuotaService;
        this.ticketShowService = ticketShowService;
        this.ticketSessionService = ticketSessionService;
        this.databaseTimeService = databaseTimeService;
    }

    /** 在事务内创建手动选座订单并占用对应座位。 */
    @Transactional
    public OrderPlacementResult create(
            Long userId, Long sessionId, List<Long> seatIds, String idempotencyKey, String requestHash) {
        TicketSession session = ticketSessionService.findByIdForUpdate(sessionId);
        if (session == null) {
            return null;
        }
        TicketOrder existingOrder = ticketOrderService.findByUserIdAndIdempotencyKeyForUpdate(userId, idempotencyKey);
        if (existingOrder != null) {
            if (!existingOrder.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的购买内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new OrderPlacementResult(existingOrder, false);
        } else {
            if (!"PUBLISHED".equals(session.getStatus())) {
                throw new BusinessConflictException("当前场次不允许下单", ErrorCode.SALE_UNAVAILABLE);
            }
        }
        ticketUserQuotaService.holdQuota(
                userId,
                sessionId,
                seatIds.size(),
                session.getMaxBuyLimit()
        );
        List<TicketSessionSeat> seats = new ArrayList<>();
        for (Long seatId : seatIds) {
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
            seats.add(seat);
        }
        LocalDateTime now = databaseTimeService.currentUtcTime();
        if (now.isBefore(session.getSaleStartTime())
                || !now.isBefore(session.getSaleEndTime())) {
            throw new BusinessConflictException("当前不在售票时间内", ErrorCode.SALE_UNAVAILABLE);
        }
        LocalDateTime expireTime = now.plusMinutes(15);

        if (expireTime.isAfter(session.getStartTime())) {
            expireTime = session.getStartTime();
        }
        BigDecimal totalAmount = BigDecimal.ZERO;

        for (TicketSessionSeat seat : seats) {
            totalAmount = totalAmount.add(seat.getPrice());
        }
        TicketShow show = ticketShowService.findById(session.getShowId());
        if (show == null) {
            throw new IllegalStateException("场次关联的演出不存在");
        }

        TicketOrder order = new TicketOrder();
        order.setUserId(userId);
        order.setSessionId(sessionId);
        order.setStatus("PENDING_PAYMENT");
        order.setSeatCount(seats.size());
        order.setTotalAmount(totalAmount);
        order.setExpireTime(expireTime);
        order.setIdempotencyKey(idempotencyKey);
        order.setRequestHash(requestHash);
        order.setShowTitle(show.getTitle());
        order.setVenueName(session.getVenueName());
        order.setSessionStartTime(session.getStartTime());

        List<TicketOrderItem> items = new ArrayList<>();
        for (TicketSessionSeat seat : seats) {
            TicketOrderItem item = new TicketOrderItem();
            item.setSessionSeatId(seat.getId());
            item.setSeatLabel(seat.getSeatLabel());
            item.setDealPrice(seat.getPrice());
            items.add(item);
        }
        Long orderId = ticketOrderService.createOrder(order, items);
        for (TicketSessionSeat seat : seats) {
            ticketSessionSeatService.holdAvailableSeat(
                    seat.getId(),
                    orderId,
                    order.getExpireTime()
            );
        }
        return new OrderPlacementResult(order, true);
    }
}
