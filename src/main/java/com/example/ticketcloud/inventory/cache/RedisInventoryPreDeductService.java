package com.example.ticketcloud.inventory.cache;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** 热门场次 Redis + Lua 原子预扣与回滚服务；Redis 故障或未预热时自动降级直连 MySQL 强一致事务。 */
@Component
public class RedisInventoryPreDeductService {

    private static final Logger log = LoggerFactory.getLogger(RedisInventoryPreDeductService.class);

    public enum PreDeductOutcome {
        /** 预扣成功，后续若 MySQL 落库失败必须补偿回滚 Redis。 */
        DEDUCTED,
        /** 未启用、场次未预热或 Redis 不可用，直接放行由 MySQL 锁兜底。 */
        SKIPPED
    }

    private final StringRedisTemplate redisTemplate;
    private final RedissonClientHolder redissonClientHolder;
    private final boolean enabled;
    private final Duration stockTtl;
    private final DefaultRedisScript<Long> preDeductScript;
    private final DefaultRedisScript<Long> rollbackScript;

    public RedisInventoryPreDeductService(
            StringRedisTemplate redisTemplate,
            RedissonClientHolder redissonClientHolder,
            @Value("${ticket.inventory.pre-deduct.enabled:true}") boolean enabled,
            @Value("${ticket.inventory.pre-deduct.ttl-seconds:86400}") long ttlSeconds) {
        this.redisTemplate = redisTemplate;
        this.redissonClientHolder = redissonClientHolder;
        this.enabled = enabled;
        this.stockTtl = Duration.ofSeconds(Math.max(60L, ttlSeconds));

        this.preDeductScript = new DefaultRedisScript<>();
        this.preDeductScript.setLocation(new ClassPathResource("lua/pre_deduct_seats.lua"));
        this.preDeductScript.setResultType(Long.class);

        this.rollbackScript = new DefaultRedisScript<>();
        this.rollbackScript.setLocation(new ClassPathResource("lua/rollback_pre_deduct.lua"));
        this.rollbackScript.setResultType(Long.class);
    }

    public String stockKey(Long sessionId) {
        return "ticket:v1:session:" + sessionId + ":stock";
    }

    public String metaKey(Long sessionId) {
        return "ticket:v1:session:" + sessionId + ":meta";
    }

    public String quotaKey(Long sessionId) {
        return "ticket:v1:session:" + sessionId + ":quota";
    }

    /** 预热场次座位可售状态与限购元数据到 Redis，并使用 Redisson 分布式锁串行化预热过程。 */
    public boolean preheatStock(TicketSession session, List<TicketSessionSeat> seats) {
        if (!enabled || session == null || seats == null) {
            return false;
        }
        Long sessionId = session.getId();
        RLock lock = null;
        boolean locked = false;
        try {
            Optional<RedissonClient> clientOpt = redissonClientHolder.getClient();
            if (clientOpt.isPresent()) {
                try {
                    lock = clientOpt.get().getLock("ticket:v1:session:" + sessionId + ":preheat-lock");
                    locked = lock.tryLock(500, 10_000, TimeUnit.MILLISECONDS);
                } catch (Exception ex) {
                    log.warn("获取 Redisson 预热锁异常，继续执行预热: sessionId={}, reason={}", sessionId, ex.getMessage());
                }
            }

            Map<String, String> stockMap = new HashMap<>(seats.size());
            for (TicketSessionSeat seat : seats) {
                stockMap.put(seat.getId().toString(), "AVAILABLE".equals(seat.getStatus()) ? "1" : "0");
            }
            Map<String, String> metaMap = Map.of(
                    "preheated", "1",
                    "status", session.getStatus(),
                    "maxBuyLimit", String.valueOf(session.getMaxBuyLimit())
            );

            redisTemplate.opsForHash().putAll(stockKey(sessionId), stockMap);
            redisTemplate.expire(stockKey(sessionId), stockTtl);
            redisTemplate.opsForHash().putAll(metaKey(sessionId), metaMap);
            redisTemplate.expire(metaKey(sessionId), stockTtl);
            return true;
        } catch (Exception ex) {
            log.warn("预热场次库存到 Redis 失败: sessionId={}, reason={}", sessionId, ex.getMessage());
            return false;
        } finally {
            if (locked && lock != null) {
                try {
                    if (lock.isHeldByCurrentThread()) {
                        lock.unlock();
                    }
                } catch (Exception ex) {
                    log.warn("释放 Redisson 预热锁失败: sessionId={}, reason={}", sessionId, ex.getMessage());
                }
            }
        }
    }

    /** 执行 Lua 原子预扣：校验状态、限购与目标座位可售并扣减；未预热或 Redis 故障时返回 SKIPPED 降级直连 MySQL。 */
    public PreDeductOutcome tryPreDeductManual(Long sessionId, Long userId, List<Long> seatIds) {
        if (!enabled || sessionId == null || userId == null || seatIds == null || seatIds.isEmpty()) {
            return PreDeductOutcome.SKIPPED;
        }
        List<String> keys = List.of(stockKey(sessionId), metaKey(sessionId), quotaKey(sessionId));
        List<String> args = new ArrayList<>(seatIds.size() + 2);
        args.add(userId.toString());
        args.add(String.valueOf(seatIds.size()));
        for (Long seatId : seatIds) {
            args.add(seatId.toString());
        }

        Long code;
        try {
            code = redisTemplate.execute(preDeductScript, keys, args.toArray());
        } catch (Exception ex) {
            log.warn("Redis Lua 预扣异常，自动降级直连 MySQL 事务: sessionId={}, userId={}, reason={}",
                    sessionId, userId, ex.getMessage());
            return PreDeductOutcome.SKIPPED;
        }

        if (code == null || code == 0L) {
            return PreDeductOutcome.SKIPPED;
        }
        if (code == 1L) {
            return PreDeductOutcome.DEDUCTED;
        }
        if (code == -1L) {
            throw new BusinessConflictException("所选座位已不可购买", ErrorCode.SEAT_UNAVAILABLE);
        }
        if (code == -2L) {
            throw new BusinessConflictException("超过本场次限购数量", ErrorCode.QUOTA_EXCEEDED);
        }
        if (code == -3L) {
            throw new BusinessConflictException("当前场次不允许下单", ErrorCode.SALE_UNAVAILABLE);
        }
        return PreDeductOutcome.SKIPPED;
    }

    /** 立即执行 Lua 补偿回滚 Redis 预扣库存与用户额度。 */
    public void rollbackPreDeduct(Long sessionId, Long userId, List<Long> seatIds) {
        if (!enabled || sessionId == null || userId == null || seatIds == null || seatIds.isEmpty()) {
            return;
        }
        List<String> keys = List.of(stockKey(sessionId), quotaKey(sessionId));
        List<String> args = new ArrayList<>(seatIds.size() + 2);
        args.add(userId.toString());
        args.add(String.valueOf(seatIds.size()));
        for (Long seatId : seatIds) {
            args.add(seatId.toString());
        }
        try {
            redisTemplate.execute(rollbackScript, keys, args.toArray());
        } catch (Exception ex) {
            log.warn("Redis Lua 预扣回滚失败: sessionId={}, userId={}, reason={}", sessionId, userId, ex.getMessage());
        }
    }

    /** 在关单（取消/过期）事务提交后恢复 Redis 预扣座位与额度。 */
    public void rollbackPreDeductAfterCommit(Long sessionId, Long userId, List<Long> seatIds) {
        if (!enabled || sessionId == null || userId == null || seatIds == null || seatIds.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    rollbackPreDeduct(sessionId, userId, seatIds);
                }
            });
        } else {
            rollbackPreDeduct(sessionId, userId, seatIds);
        }
    }
}
