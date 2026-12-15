package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.model.TicketUserQuota;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.booking.service.TicketUserQuotaService;
import com.example.ticketcloud.inventory.cache.RedisInventoryPreDeductService;
import com.example.ticketcloud.inventory.cache.RedisSeatMapCache;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.messaging.service.OutboxService;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class OrderClosingService {
    private final TicketOrderService ticketOrderService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final RedisSeatMapCache redisSeatMapCache;
    private final RedisInventoryPreDeductService redisInventoryPreDeductService;
    private final OutboxService outboxService;

    OrderClosingService(
            TicketOrderService ticketOrderService,
            TicketSessionSeatService ticketSessionSeatService,
            TicketUserQuotaService ticketUserQuotaService,
            RedisSeatMapCache redisSeatMapCache,
            RedisInventoryPreDeductService redisInventoryPreDeductService,
            OutboxService outboxService) {
        this.ticketOrderService = ticketOrderService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.ticketUserQuotaService = ticketUserQuotaService;
        this.redisSeatMapCache = redisSeatMapCache;
        this.redisInventoryPreDeductService = redisInventoryPreDeductService;
        this.outboxService = outboxService;
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void closePendingOrderInTransaction(@NonNull TicketOrder order, String targetStatus, LocalDateTime closedAt){
        List<Long> seatIds = ticketOrderService.findSeatIdsByOrderId(order.getId());
        ticketOrderService.closePendingOrder(order.getId() , targetStatus , closedAt);
        ticketSessionSeatService.releaseHeldSeatsByOrder(order.getSessionId(), order.getId(), order.getSeatCount());
        ticketUserQuotaService.releaseQuota(order.getUserId(),  order.getSessionId() , order.getSeatCount());
        order.setStatus(targetStatus);
        order.setClosedAt(closedAt);
        outboxService.recordWaitlistWakeup(order.getSessionId());
        redisSeatMapCache.evictAvailabilityAfterCommit(order.getSessionId());
        redisInventoryPreDeductService.rollbackPreDeductAfterCommit(order.getSessionId(), order.getUserId(), seatIds);
    }
}
