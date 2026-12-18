package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.cache.LocalSeatMapCache;
import com.example.ticketcloud.inventory.cache.RedisSeatMapCache;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.web.dto.CompactSeatMapResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TASK-26 单元测试：
 * 验证 Caffeine 本地 L1 缓存拦截高频读请求、L2 Redis 回填 L1、afterCommit 同步失效以及短 TTL 自动过期。
 */
@ExtendWith(MockitoExtension.class)
class LocalSeatMapCacheIT {

    @Mock
    private SeatQueryService seatQueryService;

    @Mock
    private TicketSessionService ticketSessionService;

    @Mock
    private TicketSessionSeatService ticketSessionSeatService;

    @Mock
    private DatabaseTimeService databaseTimeService;

    @Mock
    private RedisSeatMapCache redisSeatMapCache;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    private LocalSeatMapCache localSeatMapCache;
    private SeatMapService seatMapService;

    @BeforeEach
    void setUp() {
        localSeatMapCache = new LocalSeatMapCache(true, 1000L, 500L);
        seatMapService = new SeatMapService(
                seatQueryService,
                ticketSessionService,
                ticketSessionSeatService,
                databaseTimeService,
                localSeatMapCache,
                redisSeatMapCache,
                null,
                null,
                null,
                4,
                32,
                200L);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void highFrequencyReadsWithinTtlHitLocalCacheWithoutCallingRedisOrDb() {
        TicketSession session = publishedSession(100L);
        when(ticketSessionService.findById(100L)).thenReturn(session);
        when(redisSeatMapCache.getCompactSeatMap(100L)).thenReturn(Optional.empty());
        when(ticketSessionSeatService.findBySessionId(100L)).thenReturn(sampleSeats(100L, "AVAILABLE"));
        when(databaseTimeService.currentUtcTime()).thenReturn(LocalDateTime.of(2026, 12, 18, 12, 0, 0));

        // 首次查询：L1/L2 均未命中 → 回源 DB 并写入 Redis 与 L1
        CompactSeatMapResponse first = seatMapService.getCompactPublicSeatMap(100L);
        assertNotNull(first);
        assertEquals(2, first.seatCount());

        // 后续 50 次高频刷新全部命中 Caffeine L1
        for (int i = 0; i < 50; i++) {
            CompactSeatMapResponse hit = seatMapService.getCompactPublicSeatMap(100L);
            assertEquals(first.availability(), hit.availability());
        }

        verify(ticketSessionSeatService, times(1)).findBySessionId(100L);
        // 首次主读 1 次 + 回源锁内二次检查 1 次 = 2 次；后续 50 次完全零 Redis 请求
        verify(redisSeatMapCache, times(2)).getCompactSeatMap(100L);
        verify(redisSeatMapCache, times(1)).putSnapshot(eq(100L), any(CompactSeatMapResponse.class));
    }

    @Test
    void redisHitBackfillsLocalCacheForSubsequentReads() {
        TicketSession session = publishedSession(101L);
        CompactSeatMapResponse redisSnapshot = new CompactSeatMapResponse(
                1, 2, Instant.parse("2026-12-18T12:00:00Z"), "Aw==", List.of());

        when(ticketSessionService.findById(101L)).thenReturn(session);
        when(redisSeatMapCache.getCompactSeatMap(101L)).thenReturn(Optional.of(redisSnapshot));

        CompactSeatMapResponse first = seatMapService.getCompactPublicSeatMap(101L);
        CompactSeatMapResponse second = seatMapService.getCompactPublicSeatMap(101L);

        assertEquals("Aw==", first.availability());
        assertEquals("Aw==", second.availability());
        verify(redisSeatMapCache, times(1)).getCompactSeatMap(101L);
        verify(ticketSessionSeatService, times(0)).findBySessionId(101L);
    }

    @Test
    void evictAfterCommitInvalidatesBothLocalCacheAndRedis() {
        RedisSeatMapCache realRedisCache = new RedisSeatMapCache(
                stringRedisTemplate, new ObjectMapper(), localSeatMapCache, true, 86400L, 3L);
        CompactSeatMapResponse snapshot = new CompactSeatMapResponse(
                1, 2, Instant.parse("2026-12-18T12:00:00Z"), "Aw==", List.of());
        localSeatMapCache.put(200L, snapshot);
        assertTrue(localSeatMapCache.get(200L).isPresent());

        // 模拟事务中注册 afterCommit：提交前缓存仍存在，提交后 L1 与 Redis 同步失效
        TransactionSynchronizationManager.initSynchronization();
        realRedisCache.evictAvailabilityAfterCommit(200L);
        assertTrue(localSeatMapCache.get(200L).isPresent());

        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        TransactionSynchronizationManager.clearSynchronization();

        assertFalse(localSeatMapCache.get(200L).isPresent());
        verify(stringRedisTemplate, times(1)).delete(realRedisCache.availabilityKey(200L));
    }

    @Test
    void localCacheExpiresAfterConfiguredShortTtl() throws InterruptedException {
        LocalSeatMapCache shortLived = new LocalSeatMapCache(true, 60L, 100L);
        CompactSeatMapResponse snapshot = new CompactSeatMapResponse(
                1, 1, Instant.parse("2026-12-18T12:00:00Z"), "AQ==", List.of());

        shortLived.put(300L, snapshot);
        assertTrue(shortLived.get(300L).isPresent());

        Thread.sleep(100L);
        assertFalse(shortLived.get(300L).isPresent());
    }

    private TicketSession publishedSession(Long id) {
        TicketSession session = new TicketSession();
        session.setId(id);
        session.setStatus("PUBLISHED");
        return session;
    }

    private List<TicketSessionSeat> sampleSeats(Long sessionId, String status) {
        TicketSessionSeat s0 = new TicketSessionSeat();
        s0.setId(1L);
        s0.setSessionId(sessionId);
        s0.setZoneCode("A");
        s0.setZoneName("内场A区");
        s0.setRowNo(1);
        s0.setSegmentNo(1);
        s0.setPositionNo(1);
        s0.setSeatOffset(0);
        s0.setSeatLabel("A-1-1");
        s0.setPrice(new BigDecimal("380.00"));
        s0.setStatus(status);

        TicketSessionSeat s1 = new TicketSessionSeat();
        s1.setId(2L);
        s1.setSessionId(sessionId);
        s1.setZoneCode("A");
        s1.setZoneName("内场A区");
        s1.setRowNo(1);
        s1.setSegmentNo(1);
        s1.setPositionNo(2);
        s1.setSeatOffset(1);
        s1.setSeatLabel("A-1-2");
        s1.setPrice(new BigDecimal("380.00"));
        s1.setStatus(status);

        return List.of(s0, s1);
    }
}
