package com.example.ticketcloud.inventory.service;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.mapper.TicketSessionSeatMapper;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class TicketSessionSeatService {
    private final TicketSessionSeatMapper ticketSessionSeatMapper;
    TicketSessionSeatService(TicketSessionSeatMapper mapper){
        this.ticketSessionSeatMapper = mapper;
    }
    public int initialize(Long sessionId , List<TicketSessionSeat> seats){
        if(ticketSessionSeatMapper.countBySessionId(sessionId) > 0){
            throw new BusinessConflictException("该场次已经初始化过座位");
        }
        int i = 0;
        for(TicketSessionSeat seat : seats){
            seat.setSessionId(sessionId);
            seat.setSeatOffset(i);
            seat.setStatus("AVAILABLE");
            seat.setCurrentOrderId(null);
            seat.setHoldUntil(null);
            if(ticketSessionSeatMapper.insert(seat) != 1){
                throw new IllegalStateException("初始化座位失败，插入行数不符合预期");
            }
            i ++;
        }
        return seats.size();
    }
    public List<TicketSessionSeat> findBySessionId(Long sessionId){
        return ticketSessionSeatMapper.findBySessionId(sessionId);
    }
    public boolean hasSeats(Long sessionId){
        return ticketSessionSeatMapper.countBySessionId(sessionId) > 0;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public TicketSessionSeat findByIdForUpdate(Long id){
        return ticketSessionSeatMapper.findByIdForUpdate(id);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAvailableSeat(Long id , Long orderId , LocalDateTime holdUntil){
        if(id == null || orderId == null || holdUntil == null){
            throw new IllegalArgumentException("座位ID、订单ID和占用截止时间不能为空");
        }
        int rows = ticketSessionSeatMapper.holdAvailableSeat(id , orderId , holdUntil);
        if(rows ==  0){
            throw new BusinessConflictException("座位不存在或已不可购买");
        }else if(rows != 1){
            throw new IllegalStateException("占用座位失败，更新行数异常");
        }
    }
}
