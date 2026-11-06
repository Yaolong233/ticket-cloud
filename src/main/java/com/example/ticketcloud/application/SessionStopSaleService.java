package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.mapper.TicketSessionMapper;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.mapper.TicketSessionSeatMapper;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SessionStopSaleService {
    private final TicketSessionService ticketSessionService;
//    private final TicketSessionSeatMapper ticketSessionSeatMapper;
    SessionStopSaleService(TicketSessionService ticketSessionService){
        this.ticketSessionService = ticketSessionService;
//        this.ticketSessionSeatMapper = ticketSessionSeatMapper;
    }
    @Transactional
    public boolean stopSale(Long sessionId){
        TicketSession session = ticketSessionService.findByIdForUpdate(sessionId);
        if(session == null){
            return false;
        }
        if(!session.getStatus().equals("PUBLISHED")){
            throw new BusinessConflictException("只有已发布场次可以停售");
        }
        int result = ticketSessionService.stopSale(sessionId);
        if(result != 1){
            throw new IllegalStateException("停售失败，更新行数异常");
        }
        return true;
    }
}
