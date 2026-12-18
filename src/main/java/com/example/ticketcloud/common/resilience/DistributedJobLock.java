package com.example.ticketcloud.common.resilience;

import com.example.ticketcloud.inventory.cache.RedissonClientHolder;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * 基于 Redisson 的非阻塞分布式定时任务锁（TASK-27）：
 * 支持多实例部署下同一周期仅由抢到锁的节点执行扫描；
 * 当 Redis 不可用或未开启分布式锁时，平滑退化为本地执行以保证兜底任务不中断。
 */
@Component
public class DistributedJobLock {

    private static final Logger log = LoggerFactory.getLogger(DistributedJobLock.class);
    private static final String KEY_PREFIX = "ticket:v1:job-lock:";

    private final RedissonClientHolder redissonClientHolder;
    private final boolean enabled;

    public DistributedJobLock(
            RedissonClientHolder redissonClientHolder,
            @Value("${ticket.job.distributed-lock.enabled:true}") boolean enabled) {
        this.redissonClientHolder = redissonClientHolder;
        this.enabled = enabled;
    }

    /**
     * 尝试获取非阻塞分布式锁并执行任务。
     *
     * @param lockKey      任务锁名（不含前缀）
     * @param leaseSeconds 锁租期（秒），防止节点宕机后死锁
     * @param task         实际执行的定时任务逻辑
     * @return true 表示本实例执行了任务（含降级本地执行），false 表示锁已被其他实例持有而跳过
     */
    public boolean runWithLock(String lockKey, long leaseSeconds, Runnable task) {
        if (!enabled || redissonClientHolder == null) {
            task.run();
            return true;
        }

        Optional<RedissonClient> clientOpt = redissonClientHolder.getClient();
        if (clientOpt.isEmpty()) {
            task.run();
            return true;
        }

        RLock lock = null;
        boolean acquired = false;
        try {
            lock = clientOpt.get().getLock(KEY_PREFIX + lockKey);
            acquired = lock.tryLock(0L, Math.max(1L, leaseSeconds), TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("获取分布式任务锁被中断，本轮跳过: lockKey={}", lockKey);
            return false;
        } catch (Exception ex) {
            log.warn("获取分布式任务锁异常，平滑退化为本地执行: lockKey={}, reason={}", lockKey, ex.getMessage());
            task.run();
            return true;
        }

        if (!acquired) {
            log.debug("分布式任务锁已被其他实例持有，本轮跳过: lockKey={}", lockKey);
            return false;
        }

        try {
            task.run();
            return true;
        } finally {
            try {
                if (lock != null && lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            } catch (Exception ex) {
                log.warn("释放分布式任务锁失败（将由租期自动过期）: lockKey={}, reason={}", lockKey, ex.getMessage());
            }
        }
    }
}
