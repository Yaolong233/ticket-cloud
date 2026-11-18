package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.mapper.TicketSessionMapper;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.mapper.TicketSessionSeatMapper;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 在事务中将已发布的场次改为停售。 */
@Service
public class SessionStopSaleService {
    private final TicketSessionService ticketSessionService;
//    private final TicketSessionSeatMapper ticketSessionSeatMapper;
    /** 注入SessionStopSaleService执行业务所需的依赖。 */
    SessionStopSaleService(TicketSessionService ticketSessionService){
        this.ticketSessionService = ticketSessionService;
//        this.ticketSessionSeatMapper = ticketSessionSeatMapper;
    }
    /** 将已发布场次改为停售。 */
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
