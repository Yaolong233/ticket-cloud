package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.inventory.mapper.TicketSessionSeatMapper;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class SeatQueryService {
    private final TicketSessionService ticketSessionService;
    private final TicketSessionSeatService ticketSessionSeatService;
    SeatQueryService(TicketSessionService ticketSessionService , TicketSessionSeatService ticketSessionSeatService){
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.ticketSessionService = ticketSessionService;
    }
    public List<TicketSessionSeat> findBySessionId(Long sessionId){
        TicketSession session = ticketSessionService.findById(sessionId);
        if(session == null){
            return null;
        }
        return ticketSessionSeatService.findBySessionId(sessionId);
    }
    public List<TicketSessionSeat> findPublicSeatsBySessionId(Long sessionId){
       TicketSession session = ticketSessionService.findById(sessionId);
       if (session == null){
           return null;
       }
       String status = session.getStatus();
       if (!status.equals("PUBLISHED") && !(status.equals("STOPPED"))){
           return null;
       }
        return ticketSessionSeatService.findBySessionId(sessionId);
    }

}
