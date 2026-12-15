package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.model.TicketUserQuota;
import com.example.ticketcloud.booking.service.TicketUserQuotaService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.ContiguousSeatSelector;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.waitlist.mapper.TicketWaitlistMapper;
import com.example.ticketcloud.waitlist.model.TicketWaitlist;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 单条候补撮合兑现事务服务：在单事务内完成状态核验、额度分级校验、连座锁定与建单兑现（TASK-20）。 */
@Service
public class WaitlistMatchingService {

    private final TicketWaitlistMapper ticketWaitlistMapper;
    private final TicketSessionService ticketSessionService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final ContiguousSeatSelector contiguousSeatSelector;
    private final OrderCreationService orderCreationService;
    private final DatabaseTimeService databaseTimeService;

    public WaitlistMatchingService(
            TicketWaitlistMapper ticketWaitlistMapper,
            TicketSessionService ticketSessionService,
            TicketUserQuotaService ticketUserQuotaService,
            TicketSessionSeatService ticketSessionSeatService,
            ContiguousSeatSelector contiguousSeatSelector,
            OrderCreationService orderCreationService,
            DatabaseTimeService databaseTimeService) {
        this.ticketWaitlistMapper = ticketWaitlistMapper;
        this.ticketSessionService = ticketSessionService;
        this.ticketUserQuotaService = ticketUserQuotaService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.contiguousSeatSelector = contiguousSeatSelector;
        this.orderCreationService = orderCreationService;
        this.databaseTimeService = databaseTimeService;
    }

    /** 尝试撮合单条 WAITING 候补；返回 true 表示本轮成功兑现并生成待支付订单。 */
    @Transactional
    public boolean tryMatchSingleWaitlist(Long waitlistId) {
        if (waitlistId == null || waitlistId <= 0) {
            return false;
        }
        TicketWaitlist snapshot = ticketWaitlistMapper.findById(waitlistId);
        if (snapshot == null || !"WAITING".equals(snapshot.getStatus())) {
            return false;
        }

        // 固定锁序：场次共享锁 -> 用户场次额度行锁 -> 候补行锁 -> 座位按 ID 升序行锁
        TicketSession session = ticketSessionService.findByIdForShare(snapshot.getSessionId());
        if (session == null) {
            return false;
        }
        TicketUserQuota quota = ticketUserQuotaService.ensureAndLockQuota(snapshot.getUserId(), snapshot.getSessionId());
        TicketWaitlist waitlist = ticketWaitlistMapper.findByIdForUpdate(waitlistId);
        if (waitlist == null || !"WAITING".equals(waitlist.getStatus()) || waitlist.getFulfilledOrderId() != null) {
            return false;
        }

        LocalDateTime now = databaseTimeService.currentUtcTime();

        // 1. 停售或到期判定
        if (!"PUBLISHED".equals(session.getStatus())) {
            ticketWaitlistMapper.markTerminal(waitlistId, "EXPIRED", "SALE_STOPPED");
            return false;
        }
        if (!now.isBefore(waitlist.getExpireTime()) || !now.isBefore(session.getSaleEndTime())) {
            ticketWaitlistMapper.markTerminal(waitlistId, "EXPIRED", "EXPIRED");
            return false;
        }

        // 2. 额度分级校验：区分永久超限（LIMIT_REJECTED）与暂时超限（保留 WAITING）
        int needCount = waitlist.getNeedCount();
        int maxBuyLimit = session.getMaxBuyLimit();
        if ((long) quota.getPaidCount() + needCount > maxBuyLimit) {
            ticketWaitlistMapper.markTerminal(waitlistId, "LIMIT_REJECTED", "QUOTA_LIMIT_EXCEEDED");
            return false;
        }
        if ((long) quota.getPaidCount() + quota.getHeldCount() + needCount > maxBuyLimit) {
            return false;
        }

        // 3. 在目标区域内用滑动窗口寻找连续可售座位
        List<TicketSessionSeat> zoneSeats =
                ticketSessionSeatService.findBySessionIdAndZoneCodeOrdered(session.getId(), waitlist.getZoneCode());
        List<TicketSessionSeat> candidates = contiguousSeatSelector.select(zoneSeats, needCount);
        if (candidates.isEmpty()) {
            return false;
        }

        List<Long> sortedSeatIds = candidates.stream()
                .map(TicketSessionSeat::getId)
                .sorted()
                .toList();

        List<TicketSessionSeat> lockedSeats = new ArrayList<>(sortedSeatIds.size());
        for (Long seatId : sortedSeatIds) {
            TicketSessionSeat seat = ticketSessionSeatService.findByIdForUpdate(seatId);
            if (seat == null || !Objects.equals(seat.getSessionId(), session.getId()) || !"AVAILABLE".equals(seat.getStatus())) {
                return false;
            }
            lockedSeats.add(seat);
        }

        // 4. 同事务建待支付订单并更新候补为 FULFILLED
        TicketOrder order = orderCreationService.createOrderForWaitlistInTransaction(
                session, waitlist.getUserId(), lockedSeats, waitlistId, now);
        int rows = ticketWaitlistMapper.markFulfilled(waitlistId, order.getId());
        if (rows != 1) {
            throw new IllegalStateException("更新候补兑现状态失败，影响行数异常");
        }
        return true;
    }
}
