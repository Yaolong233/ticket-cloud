package com.example.ticketcloud.booking.service;

import com.example.ticketcloud.booking.mapper.TicketOrderItemMapper;
import com.example.ticketcloud.booking.mapper.TicketOrderMapper;
import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.model.TicketOrderItem;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class TicketOrderService {
    private final TicketOrderMapper ticketOrderMapper;
    private  final TicketOrderItemMapper ticketOrderItemMapper;
    TicketOrderService(TicketOrderMapper ticketOrderMapper , TicketOrderItemMapper ticketOrderItemMapper){
        this.ticketOrderItemMapper = ticketOrderItemMapper;
        this.ticketOrderMapper = ticketOrderMapper;
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public Long createOrder(TicketOrder order , List<TicketOrderItem> items){
        if (order == null || order.getSeatCount() == null
                || items == null || items.isEmpty()
                || items.size() != order.getSeatCount()) {
            throw new IllegalArgumentException("订单座位数量与明细数量不一致");
        }
        if(ticketOrderMapper.insert(order) != 1){
            throw new IllegalStateException("创建订单失败");
        }
        if (order.getId() == null) {
            throw new IllegalStateException("订单ID未回填");
        }
        for (TicketOrderItem item : items) {
            item.setOrderId(order.getId());

            if (ticketOrderItemMapper.insert(item) != 1) {
                throw new IllegalStateException("创建订单明细失败");
            }
        }
        return  order.getId();
    }
    public TicketOrder findByUserIdAndIdempotencyKey(Long userId , String idempotencyKey){
        return ticketOrderMapper.findByUserIdAndIdempotencyKey(userId , idempotencyKey);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public TicketOrder findByUserIdAndIdempotencyKeyForUpdate(Long userId , String idempotencyKey){
        return ticketOrderMapper.findByUserIdAndIdempotencyKeyForUpdate(userId , idempotencyKey);
    }

    public TicketOrder findByIdAndUserId( Long id , Long userId){
        return ticketOrderMapper.findByIdAndUserId(id , userId);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public TicketOrder findByIdAndUserIdForUpdate(Long id, Long userId) {
        return ticketOrderMapper.findByIdAndUserIdForUpdate(id, userId);
    }
}
