package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 协调场次检查与座位布局初始化。 */
@Service
public class SeatInitializationService {
    private final TicketSessionService ticketSessionService;
    private final TicketSessionSeatService ticketSessionSeatService;
    /** 注入SeatInitializationService执行业务所需的依赖。 */
    SeatInitializationService(TicketSessionSeatService ticketSessionSeatService , TicketSessionService ticketSessionService){
        this.ticketSessionService = ticketSessionService;
        this.ticketSessionSeatService = ticketSessionSeatService;
    }
    /** 初始化指定场次的座位布局。 */
    @Transactional
    public Integer initialize(Long sessionId , List<TicketSessionSeat> seats){
        TicketSession session = ticketSessionService.findByIdForUpdate(sessionId);
        if(session == null){
            return null;
        }
        if(!"DRAFT".equals(session.getStatus())){
            throw new BusinessConflictException("只有草稿场次可以初始化座位");
        }
        return ticketSessionSeatService.initialize(sessionId , seats);
    }
}
