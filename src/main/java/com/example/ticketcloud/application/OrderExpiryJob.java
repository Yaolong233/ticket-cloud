package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component
public class OrderExpiryJob {
    private static final Logger log = LoggerFactory.getLogger(OrderExpiryJob.class);
    private final TicketOrderService ticketOrderService;
    private  final DatabaseTimeService databaseTimeService;
    private final OrderExpiryService orderExpiryService;

    public OrderExpiryJob(TicketOrderService ticketOrderService, DatabaseTimeService databaseTimeService, OrderExpiryService orderExpiryService) {
        this.ticketOrderService = ticketOrderService;
        this.databaseTimeService = databaseTimeService;
        this.orderExpiryService = orderExpiryService;
    }
    @Scheduled(fixedDelay = 10000)
    public void scanAndExpireOrders(){
        LocalDateTime now = databaseTimeService.currentUtcTime();
        List<Long> expiredOrderIds = ticketOrderService.findExpiredPendingOrderIds(now, 100);
        for (Long orderId : expiredOrderIds) {
            try {
                orderExpiryService.expireSingleOrder(orderId);
            } catch (Exception e) {
                log.error("自动关闭过期订单失败, orderId={}", orderId, e);
            }
        }

    }
}
