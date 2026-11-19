package com.example.ticketcloud.booking.service;

import com.example.ticketcloud.booking.mapper.TicketUserQuotaMapper;
import com.example.ticketcloud.booking.model.TicketUserQuota;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 提供用户在单个场次的购票额度相关的业务操作。 */
@Service
public class TicketUserQuotaService {
    private final TicketUserQuotaMapper ticketUserQuotaMapper;
    /** 注入TicketUserQuotaService执行业务所需的依赖。 */
    TicketUserQuotaService(TicketUserQuotaMapper ticketUserQuotaMapper){
        this.ticketUserQuotaMapper = ticketUserQuotaMapper;
    }

    //检查用户在这个场次还有没有购票额度，有就先占用本次需要的额度。
    /** 检查场次限购并增加本次待支付占用数量。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdQuota(Long userId, Long sessionId, int count, int maxBuyLimit){
        if(count <= 0){
            throw new IllegalArgumentException("数量不能小于1");
        }
        TicketUserQuota userQuota = ticketUserQuotaMapper.findByUserIdAndSessionIdForUpdate(userId , sessionId);
        if (userQuota == null) {
            int rows = ticketUserQuotaMapper.insert(userId, sessionId);
            if (rows != 1) {
                throw new IllegalStateException("初始化用户额度失败");
            }
            userQuota = ticketUserQuotaMapper.findByUserIdAndSessionIdForUpdate(userId, sessionId);
            if (userQuota == null) {
                throw new IllegalStateException("用户额度记录不存在");
            }
        }
        long total = (long) userQuota.getHeldCount() + userQuota.getPaidCount() + count;
        if(total > maxBuyLimit){
            throw new BusinessConflictException("超过本场次限购数量");
        }
        if(ticketUserQuotaMapper.increaseHeldCount(userId , sessionId , count) != 1){
            throw new IllegalStateException("增加待支付额度失败");
        }
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseQuota(Long userId , Long sessionId , int count){
        if(sessionId == null || userId == null || count <= 0){
            throw new IllegalArgumentException("用户ID和场次ID不能为空，归还数量必须大于0");
        }
        int rows = ticketUserQuotaMapper.decreaseHeldCount(userId, sessionId, count);
        if(rows != 1){
            throw new IllegalStateException("归还额度失败，额度记录不存在或待支付数量不足");
        }

    }
    /** 锁定已有的用户场次额度记录，供取消事务按固定顺序加锁。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockQuota(Long userId, Long sessionId) {
        if (ticketUserQuotaMapper.findByUserIdAndSessionIdForUpdate(userId, sessionId) == null) {
            throw new IllegalStateException("订单对应的用户额度记录不存在");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void moveHeldQuotaToPaid(Long userId , Long sessionId , int count){
        if(sessionId == null || userId == null || count <= 0){
            throw new IllegalArgumentException("用户ID和场次ID不能为空，转为已支付的票数必须大于0");
        }
        int rows = ticketUserQuotaMapper.moveHeldQuotaToPaid(userId, sessionId, count);
        if(rows != 1){
            throw new IllegalStateException("待支付额度转为已支付失败，额度记录不存在或待支付数量不足");
        }

    }
}
