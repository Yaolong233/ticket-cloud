package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.booking.service.TicketUserQuotaService;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class OrderExpiryService {
    private final TicketOrderService ticketOrderService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final DatabaseTimeService databaseTimeService;
    private final OrderClosingService orderClosingService;

    public OrderExpiryService(TicketOrderService ticketOrderService, TicketUserQuotaService ticketUserQuotaService, DatabaseTimeService databaseTimeService, OrderClosingService orderClosingService) {
        this.ticketOrderService = ticketOrderService;
        this.ticketUserQuotaService = ticketUserQuotaService;
        this.databaseTimeService = databaseTimeService;
        this.orderClosingService = orderClosingService;
    }
    @Transactional
    public boolean expireSingleOrder(Long orderId){
        TicketOrder order = ticketOrderService.findById(orderId);
        if(order == null || !order.getStatus().equals("PENDING_PAYMENT")){
            return false;
        }
        ticketUserQuotaService.lockQuota(order.getUserId() , order.getSessionId());
        order = ticketOrderService.findByIdForUpdate(orderId);
        if(order == null || !order.getStatus().equals("PENDING_PAYMENT")){
            return false;
        }
        LocalDateTime now = databaseTimeService.currentUtcTime();
        if(now.isBefore(order.getExpireTime())){
            return false;
        }
        orderClosingService.closePendingOrderInTransaction(order , "EXPIRED" , now);

        return true;
    }
}
