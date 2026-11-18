package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.booking.service.TicketUserQuotaService;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 协调订单关闭、座位释放和额度归还。 */
@Service
public class OrderCancellationService {
    private final TicketOrderService ticketOrderService;
    private final TicketSessionService ticketSessionService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final DatabaseTimeService databaseTimeService;

    /** 注入取消订单所需的业务服务和数据库时钟。 */
    OrderCancellationService(TicketOrderService ticketOrderService , DatabaseTimeService databaseTimeService , TicketUserQuotaService ticketUserQuotaService , TicketSessionSeatService ticketSessionSeatService, TicketSessionService ticketSessionService){
        this.databaseTimeService = databaseTimeService;
        this.ticketOrderService = ticketOrderService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.ticketSessionService = ticketSessionService;
        this.ticketUserQuotaService = ticketUserQuotaService;
    }
    /** 关闭本人的待支付订单，并在同一事务中释放座位和归还额度。 */
    @Transactional
    public TicketOrder cancel(Long orderId, Long userId){
        TicketOrder order = ticketOrderService.findByIdAndUserId(orderId, userId);
        if(order == null){
            return null;
        }
        Long sessionId = order.getSessionId();
        ticketSessionService.findByIdForUpdate(sessionId);
        ticketUserQuotaService.lockQuota(userId, sessionId);
        order = ticketOrderService.findByIdAndUserIdForUpdate(orderId, userId);
        if (order == null) {
            return null;
        }
        if(order.getStatus().equals("CANCELLED") || order.getStatus().equals("EXPIRED")){
            return order;
        }
        if(!order.getStatus().equals("PENDING_PAYMENT")){
            throw new BusinessConflictException("当前订单状态不允许取消");
        }
        LocalDateTime now = databaseTimeService.currentUtcTime();
        String status = now.isBefore(order.getExpireTime()) ? "CANCELLED" : "EXPIRED";
        int seatCount = order.getSeatCount();

        // 关闭待支付订单，并记录关闭时间。
        ticketOrderService.closePendingOrder(orderId, status, now);

        // 释放这笔订单占用的座位。
        ticketSessionSeatService.releaseHeldSeatsByOrder(sessionId, orderId, seatCount);

        // 归还用户在该场次占用的购票额度。
        ticketUserQuotaService.releaseQuota(userId, sessionId, seatCount);

        // 同步内存中订单的状态和关闭时间，再返回给调用方。
        order.setStatus(status);
        order.setClosedAt(now);
        return order;
    }
}
