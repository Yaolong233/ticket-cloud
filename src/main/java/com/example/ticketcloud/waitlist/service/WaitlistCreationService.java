package com.example.ticketcloud.waitlist.service;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.waitlist.mapper.TicketWaitlistMapper;
import com.example.ticketcloud.waitlist.model.TicketWaitlist;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 在独立数据库事务内完成候补申请校验与写入。 */
@Service
public class WaitlistCreationService {

    private final TicketSessionService ticketSessionService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final TicketWaitlistMapper ticketWaitlistMapper;
    private final DatabaseTimeService databaseTimeService;

    public WaitlistCreationService(
            TicketSessionService ticketSessionService,
            TicketSessionSeatService ticketSessionSeatService,
            TicketWaitlistMapper ticketWaitlistMapper,
            DatabaseTimeService databaseTimeService) {
        this.ticketSessionService = ticketSessionService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.ticketWaitlistMapper = ticketWaitlistMapper;
        this.databaseTimeService = databaseTimeService;
    }

    @Transactional
    public WaitlistPlacementResult create(
            Long userId,
            Long sessionId,
            String normalizedZoneCode,
            int needCount,
            String requestKey,
            String requestHash) {
        TicketSession session = ticketSessionService.findByIdForUpdate(sessionId);
        if (session == null) {
            return null;
        }

        TicketWaitlist existing = ticketWaitlistMapper.findByUserIdAndRequestKey(userId, requestKey);
        if (existing != null) {
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的候补内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new WaitlistPlacementResult(existing, false);
        }

        if (!"PUBLISHED".equals(session.getStatus())) {
            throw new BusinessConflictException("当前场次不允许申请候补", ErrorCode.SALE_UNAVAILABLE);
        }
        LocalDateTime now = databaseTimeService.currentUtcTime();
        if (!now.isBefore(session.getSaleEndTime())) {
            throw new BusinessConflictException("当前场次已过售卖截止时间，无法申请候补", ErrorCode.SALE_UNAVAILABLE);
        }
        if (!ticketSessionSeatService.existsZoneInSession(sessionId, normalizedZoneCode)) {
            throw new IllegalArgumentException("当前场次不存在指定区域");
        }
        if (ticketWaitlistMapper.countActiveWaiting(userId, sessionId, normalizedZoneCode) > 0) {
            throw new BusinessConflictException("同一场次该区域已有进行中的候补申请", ErrorCode.WAITLIST_ALREADY_ACTIVE);
        }

        TicketWaitlist waitlist = new TicketWaitlist();
        waitlist.setUserId(userId);
        waitlist.setSessionId(sessionId);
        waitlist.setZoneCode(normalizedZoneCode);
        waitlist.setNeedCount(needCount);
        waitlist.setStatus("WAITING");
        waitlist.setTerminalReason(null);
        waitlist.setFulfilledOrderId(null);
        waitlist.setRequestKey(requestKey);
        waitlist.setRequestHash(requestHash);
        waitlist.setExpireTime(session.getSaleEndTime());

        if (ticketWaitlistMapper.insert(waitlist) != 1 || waitlist.getId() == null) {
            throw new IllegalStateException("创建候补申请失败");
        }
        TicketWaitlist persisted = ticketWaitlistMapper.findById(waitlist.getId());
        return new WaitlistPlacementResult(persisted != null ? persisted : waitlist, true);
    }
}
