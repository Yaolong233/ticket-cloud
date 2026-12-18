package com.example.ticketcloud.common;

import com.example.ticketcloud.common.resilience.DistributedJobLock;
import com.example.ticketcloud.inventory.cache.RedissonClientHolder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * TASK-27 单元测试：
 * 验证多实例定时任务抢锁互斥、释放锁、Redis 不可用平滑降级本地执行及总开关关闭语义。
 */
@ExtendWith(MockitoExtension.class)
class DistributedJobLockTest {

    @Mock
    private RedissonClientHolder redissonClientHolder;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    @Test
    void executesTaskAndUnlocksWhenDistributedLockAcquired() throws InterruptedException {
        when(redissonClientHolder.getClient()).thenReturn(Optional.of(redissonClient));
        when(redissonClient.getLock("ticket:v1:job-lock:order-expiry-scan")).thenReturn(rLock);
        when(rLock.tryLock(0L, 25L, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        DistributedJobLock jobLock = new DistributedJobLock(redissonClientHolder, true);
        AtomicInteger runs = new AtomicInteger();

        boolean executed = jobLock.runWithLock("order-expiry-scan", 25L, runs::incrementAndGet);

        assertTrue(executed);
        assertEquals(1, runs.get());
        verify(rLock).unlock();
    }

    @Test
    void skipsTaskWhenLockHeldByAnotherInstance() throws InterruptedException {
        when(redissonClientHolder.getClient()).thenReturn(Optional.of(redissonClient));
        when(redissonClient.getLock("ticket:v1:job-lock:waitlist-sweep")).thenReturn(rLock);
        when(rLock.tryLock(0L, 30L, TimeUnit.SECONDS)).thenReturn(false);

        DistributedJobLock jobLock = new DistributedJobLock(redissonClientHolder, true);
        AtomicInteger runs = new AtomicInteger();

        boolean executed = jobLock.runWithLock("waitlist-sweep", 30L, runs::incrementAndGet);

        assertFalse(executed);
        assertEquals(0, runs.get());
        verify(rLock, never()).unlock();
    }

    @Test
    void fallsBackToLocalExecutionWhenRedisUnavailableOrThrows() throws InterruptedException {
        DistributedJobLock jobLock = new DistributedJobLock(redissonClientHolder, true);
        AtomicInteger runs = new AtomicInteger();

        // 场景 1: Redisson 未连接（返回 empty）
        when(redissonClientHolder.getClient()).thenReturn(Optional.empty());
        assertTrue(jobLock.runWithLock("outbox-compensation", 45L, runs::incrementAndGet));
        assertEquals(1, runs.get());

        // 场景 2: Redisson tryLock 抛连接异常
        when(redissonClientHolder.getClient()).thenReturn(Optional.of(redissonClient));
        when(redissonClient.getLock("ticket:v1:job-lock:outbox-compensation")).thenReturn(rLock);
        when(rLock.tryLock(0L, 45L, TimeUnit.SECONDS)).thenThrow(new RuntimeException("redis timeout"));

        assertTrue(jobLock.runWithLock("outbox-compensation", 45L, runs::incrementAndGet));
        assertEquals(2, runs.get());
    }

    @Test
    void executesDirectlyWithoutTouchingRedissonWhenDisabled() {
        DistributedJobLock jobLock = new DistributedJobLock(redissonClientHolder, false);
        AtomicInteger runs = new AtomicInteger();

        boolean executed = jobLock.runWithLock("order-expiry-scan", 25L, runs::incrementAndGet);

        assertTrue(executed);
        assertEquals(1, runs.get());
        verifyNoInteractions(redissonClientHolder);
    }
}
