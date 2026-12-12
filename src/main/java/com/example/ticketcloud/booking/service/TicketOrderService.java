package com.example.ticketcloud.booking.service;

import com.example.ticketcloud.booking.mapper.TicketOrderItemMapper;
import com.example.ticketcloud.booking.mapper.TicketOrderMapper;
import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.model.TicketOrderItem;
import org.apache.ibatis.annotations.Param;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/** 提供订单相关的业务操作。 */
@Service
public class TicketOrderService {
    private final TicketOrderMapper ticketOrderMapper;
    private  final TicketOrderItemMapper ticketOrderItemMapper;
    /** 注入TicketOrderService执行业务所需的依赖。 */
    TicketOrderService(TicketOrderMapper ticketOrderMapper , TicketOrderItemMapper ticketOrderItemMapper){
        this.ticketOrderItemMapper = ticketOrderItemMapper;
        this.ticketOrderMapper = ticketOrderMapper;
    }
    /** 保存订单并将生成的订单编号关联到每条座位明细。 */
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
    /** 按用户和幂等键查询原订单。 */
    public TicketOrder findByUserIdAndIdempotencyKey(Long userId , String idempotencyKey){
        return ticketOrderMapper.findByUserIdAndIdempotencyKey(userId , idempotencyKey);
    }
    /** 在事务内按用户和幂等键复查并锁定原订单。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TicketOrder findByUserIdAndIdempotencyKeyForUpdate(Long userId , String idempotencyKey){
        return ticketOrderMapper.findByUserIdAndIdempotencyKeyForUpdate(userId , idempotencyKey);
    }

    /** 按订单编号和用户编号查询本人订单。 */
    public TicketOrder findByIdAndUserId( Long id , Long userId){
        return ticketOrderMapper.findByIdAndUserId(id , userId);
    }
    /** 查询并锁定属于指定用户的订单。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TicketOrder findByIdAndUserIdForUpdate(Long id, Long userId) {
        return ticketOrderMapper.findByIdAndUserIdForUpdate(id, userId);
    }
    /** 将待支付订单关闭为取消或过期并记录关闭时间。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void closePendingOrder(
            Long id, String status, LocalDateTime closedAt) {
        if(id == null || closedAt == null){
            throw new IllegalArgumentException("参数不能为空");
        }
        if (!"CANCELLED".equals(status) && !"EXPIRED".equals(status)) {
            throw new IllegalArgumentException("不支持的订单关闭状态");
        }
        int result = ticketOrderMapper.closePendingOrder(id, status, closedAt);
        if(result != 1){
            throw new IllegalStateException("关闭订单失败，更新行数异常");
        }
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void markPendingOrderPaid(Long orderId , LocalDateTime paidAt){
        if(orderId == null || paidAt == null){
            throw new IllegalArgumentException("参数不能为空");
        }
        int rows = ticketOrderMapper.markPendingOrderPaid(orderId , paidAt);
        if(rows != 1){
            throw new IllegalStateException("订单状态失败，更新行数异常");
        }
    }
    public TicketOrder findById(Long id){
        return ticketOrderMapper.findById(id);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public TicketOrder findByIdForUpdate(Long id){
        return ticketOrderMapper.findByIdForUpdate(id);
    }

    public List<Long> findExpiredPendingOrderIds(LocalDateTime now , int limit){
        return ticketOrderMapper.findExpiredPendingOrderIds(now, limit);
    }
    public Long counterByUserId(Long userId){
        return ticketOrderMapper.counterByUserId(userId);
    }
    public List<TicketOrder> findPageByUserId(Long userId , int offset , int limit){
        return ticketOrderMapper.findPageByUserId(userId, offset, limit);
    }
    public long countForAdmin(Long sessionId , String status){
        return ticketOrderMapper.countForAdmin(sessionId, status);
    }
    public List<TicketOrder> findPageForAdmin(Long sessionId , String status , int offset , int limit){
        return ticketOrderMapper.findPageForAdmin(sessionId, status, offset, limit);
    }

    /** 查询指定订单关联的全部座位编号。 */
    public List<Long> findSeatIdsByOrderId(Long orderId) {
        return ticketOrderItemMapper.findSeatIdsByOrderId(orderId);
    }
}
