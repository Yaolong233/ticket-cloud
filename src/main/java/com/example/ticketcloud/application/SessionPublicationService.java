package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.mapper.TicketSessionMapper;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.mapper.TicketSessionSeatMapper;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/** 检查场次和座位布局并发布场次。 */
@Service
public class SessionPublicationService {
    private final TicketSessionSeatService ticketSessionSeatService;
    private final TicketSessionService ticketSessionService;
    /** 注入SessionPublicationService执行业务所需的依赖。 */
    SessionPublicationService(TicketSessionService ticketSessionService , TicketSessionSeatService ticketSessionSeatService){
        this.ticketSessionService = ticketSessionService;
        this.ticketSessionSeatService = ticketSessionSeatService;
    }
    /** 检查发布条件并发布场次。 */
    @Transactional
    public boolean publish(Long sessionId){
        TicketSession session = ticketSessionService.findByIdForUpdate(sessionId);
        if(session == null){
            return false;
        }
        if (!"DRAFT".equals(session.getStatus())) {
            throw new BusinessConflictException("只有草稿场次可以发布");
        }
        if (!ticketSessionSeatService.hasSeats(sessionId)) {
            throw new BusinessConflictException("请先初始化座位再发布");
        }
        if (ticketSessionService.publishDraft(sessionId) != 1) {
            throw new IllegalStateException("发布场次失败，更新行数异常");
        }
        return true;
    }
}
