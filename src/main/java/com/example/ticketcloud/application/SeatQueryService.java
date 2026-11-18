package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.inventory.mapper.TicketSessionSeatMapper;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.springframework.stereotype.Service;

import java.util.List;

/** 按场次存在性和公开状态查询座位。 */
@Service
public class SeatQueryService {
    private final TicketSessionService ticketSessionService;
    private final TicketSessionSeatService ticketSessionSeatService;
    /** 注入SeatQueryService执行业务所需的依赖。 */
    SeatQueryService(TicketSessionService ticketSessionService , TicketSessionSeatService ticketSessionSeatService){
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.ticketSessionService = ticketSessionService;
    }
    /** 按场次编号查询座位列表。 */
    public List<TicketSessionSeat> findBySessionId(Long sessionId){
        TicketSession session = ticketSessionService.findById(sessionId);
        if(session == null){
            return null;
        }
        return ticketSessionSeatService.findBySessionId(sessionId);
    }
    /** 查询对外可见场次的座位。 */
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
