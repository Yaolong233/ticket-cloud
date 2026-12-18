package com.example.ticketcloud.inventory.cache;

import com.example.ticketcloud.web.dto.CompactSeatMapResponse;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * 座位图 Caffeine JVM 本地 L1 缓存（TASK-26）：
 * 以极短 TTL（默认 1 秒）与有界容量吸收顶流场次高频刷图热 Key 压力，
 * 构成 Caffeine (1s) → Redis (3s/24h) → MySQL 三级缓存体系。
 */
@Component
public class LocalSeatMapCache {

    private final boolean enabled;
    private final Cache<Long, CompactSeatMapResponse> cache;

    public LocalSeatMapCache(
            @Value("${ticket.seat-map.local-cache.enabled:true}") boolean enabled,
            @Value("${ticket.seat-map.local-cache.ttl-ms:1000}") long ttlMs,
            @Value("${ticket.seat-map.local-cache.max-size:500}") long maxSize) {
        this.enabled = enabled;
        this.cache = Caffeine.newBuilder()
                .maximumSize(Math.max(1L, maxSize))
                .expireAfterWrite(Duration.ofMillis(Math.max(10L, ttlMs)))
                .build();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Optional<CompactSeatMapResponse> get(Long sessionId) {
        if (!enabled || sessionId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(cache.getIfPresent(sessionId));
    }

    public void put(Long sessionId, CompactSeatMapResponse snapshot) {
        if (!enabled || sessionId == null || snapshot == null) {
            return;
        }
        cache.put(sessionId, snapshot);
    }

    public void invalidate(Long sessionId) {
        if (sessionId == null) {
            return;
        }
        cache.invalidate(sessionId);
    }

    public void invalidateAll() {
        cache.invalidateAll();
    }
}
