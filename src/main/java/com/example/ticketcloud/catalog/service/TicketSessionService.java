package com.example.ticketcloud.catalog.service;

import com.example.ticketcloud.catalog.mapper.TicketSessionMapper;
import com.example.ticketcloud.catalog.model.TicketSession;
import org.springframework.stereotype.Service;

import java.util.List;
@Service
public class TicketSessionService {
    private final TicketSessionMapper ticketSessionMapper;
    private final TicketShowService ticketShowService;
    TicketSessionService(TicketSessionMapper ticketSessionMapper , TicketShowService ticketShowService){
        this.ticketSessionMapper = ticketSessionMapper;
        this.ticketShowService = ticketShowService;
    }
    public List<TicketSession> findByShowId(Long showId){
        if (ticketShowService.findById(showId) == null) {
            return null;
        }
        return ticketSessionMapper.findByShowId(showId);
    }
}
