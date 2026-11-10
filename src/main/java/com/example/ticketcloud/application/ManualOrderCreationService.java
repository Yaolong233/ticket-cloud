package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.booking.service.TicketUserQuotaService;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ManualOrderCreationService {
    private final TicketSessionService ticketSessionService;
    private final TicketShowService ticketShowService;
    private final TicketUserQuotaService ticketUserQuotaService;
    private final TicketOrderService ticketOrderService;
    private final TicketSessionSeatService ticketSessionSeatService;

    public ManualOrderCreationService(TicketSessionService ticketSessionService, TicketShowService ticketShowService, TicketUserQuotaService ticketUserQuotaService, TicketOrderService ticketOrderService, TicketSessionSeatService ticketSessionSeatService) {
        this.ticketSessionService = ticketSessionService;
        this.ticketShowService = ticketShowService;
        this.ticketUserQuotaService = ticketUserQuotaService;
        this.ticketOrderService = ticketOrderService;
        this.ticketSessionSeatService = ticketSessionSeatService;
    }
//    @Transactional
//    public TicketOrder create(Long userId, Long sessionId, List<Long> seatIds, String idempotencyKey, String requestHash){
//
//    }
}
