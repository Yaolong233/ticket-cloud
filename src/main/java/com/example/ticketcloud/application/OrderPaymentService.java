package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.booking.service.TicketUserQuotaService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.cache.RedisSeatMapCache;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.hibernate.validator.internal.constraintvalidators.bv.notempty.NotEmptyValidatorForArray;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class OrderPaymentService {
    private final TicketOrderService ticketOrderService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final DatabaseTimeService databaseTimeService;
    private final OrderClosingService orderClosingService;
    private final RedisSeatMapCache redisSeatMapCache;

    public OrderPaymentService(
            TicketOrderService ticketOrderService,
            TicketUserQuotaService ticketUserQuotaService,
            TicketSessionSeatService ticketSessionSeatService,
            DatabaseTimeService databaseTimeService,
            OrderClosingService orderClosingService,
            RedisSeatMapCache redisSeatMapCache) {
        this.ticketOrderService = ticketOrderService;
        this.ticketUserQuotaService = ticketUserQuotaService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.databaseTimeService = databaseTimeService;
        this.orderClosingService = orderClosingService;
        this.redisSeatMapCache = redisSeatMapCache;
    }
    @Transactional
    public OrderPaymentResult pay(Long orderId, Long userId){
        TicketOrder order = ticketOrderService.findByIdAndUserId(orderId, userId);
        if(order == null){
            return null;
        }
        ticketUserQuotaService.lockQuota(userId, order.getSessionId());
        order = ticketOrderService.findByIdAndUserIdForUpdate(orderId , userId);
        if(order == null){
            return null;
        }
        if(order.getStatus().equals("PAID")){
            return new OrderPaymentResult(order , false);
        }
        if(!order.getStatus().equals("PENDING_PAYMENT")){
            throw new BusinessConflictException("当前订单状态不允许支付");
        }
        LocalDateTime now = databaseTimeService.currentUtcTime();
        if(now.isBefore(order.getExpireTime())){
            ticketOrderService.markPendingOrderPaid(orderId , now);
            ticketSessionSeatService.markHeldSeatsSoldByOrder(order.getSessionId() , orderId , order.getSeatCount());
            ticketUserQuotaService.moveHeldQuotaToPaid(userId , order.getSessionId() , order.getSeatCount());
            order.setStatus("PAID");
            order.setPaidAt(now);
            redisSeatMapCache.evictAvailabilityAfterCommit(order.getSessionId());
            return new OrderPaymentResult(order , false);
        }else{
            orderClosingService.closePendingOrderInTransaction(order , "EXPIRED" , now);
            return new OrderPaymentResult(order , true);
        }
    }
}
