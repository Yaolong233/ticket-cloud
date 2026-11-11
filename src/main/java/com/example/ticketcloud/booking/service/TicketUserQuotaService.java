package com.example.ticketcloud.booking.service;

import com.example.ticketcloud.booking.mapper.TicketUserQuotaMapper;
import com.example.ticketcloud.booking.model.TicketUserQuota;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TicketUserQuotaService {
    private final TicketUserQuotaMapper ticketUserQuotaMapper;
    TicketUserQuotaService(TicketUserQuotaMapper ticketUserQuotaMapper){
        this.ticketUserQuotaMapper = ticketUserQuotaMapper;
    }

    //检查用户在这个场次还有没有购票额度，有就先占用本次需要的额度。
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
}
