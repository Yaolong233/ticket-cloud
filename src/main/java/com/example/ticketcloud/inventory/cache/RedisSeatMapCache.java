package com.example.ticketcloud.inventory.cache;

import com.example.ticketcloud.web.dto.CompactSeatMapResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/** 管理座位图静态布局（24h TTL）与动态位图（3s TTL）的 Redis 缓存及事务提交后失效。 */
@Component
public class RedisSeatMapCache {

    private static final Logger log = LoggerFactory.getLogger(RedisSeatMapCache.class);
    public static final int LAYOUT_VERSION = 1;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final LocalSeatMapCache localSeatMapCache;
    private final boolean cacheEnabled;
    private final Duration layoutTtl;
    private final Duration availabilityTtl;

    @Autowired
    public RedisSeatMapCache(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            LocalSeatMapCache localSeatMapCache,
            @Value("${ticket.seat-map.cache.enabled:true}") boolean cacheEnabled,
            @Value("${ticket.seat-map.cache.layout-ttl-seconds:86400}") long layoutTtlSeconds,
            @Value("${ticket.seat-map.cache.availability-ttl-seconds:3}") long availabilityTtlSeconds) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.localSeatMapCache = localSeatMapCache;
        this.cacheEnabled = cacheEnabled;
        this.layoutTtl = Duration.ofSeconds(Math.max(1, layoutTtlSeconds));
        this.availabilityTtl = Duration.ofSeconds(Math.max(1, availabilityTtlSeconds));
    }

    public RedisSeatMapCache(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            boolean cacheEnabled,
            long layoutTtlSeconds,
            long availabilityTtlSeconds) {
        this(redisTemplate, objectMapper, null, cacheEnabled, layoutTtlSeconds, availabilityTtlSeconds);
    }

    public boolean isCacheEnabled() {
        return cacheEnabled;
    }

    public String layoutKey(Long sessionId) {
        return "ticket:v1:session:" + sessionId + ":layout:" + LAYOUT_VERSION;
    }

    public String availabilityKey(Long sessionId) {
        return "ticket:v1:session:" + sessionId + ":availability:" + LAYOUT_VERSION;
    }

    /** 读取并校验静态布局与动态可售位图；任一缺失、损坏、版本/长度不匹配或 Redis 异常均视为 miss。 */
    public Optional<CompactSeatMapResponse> getCompactSeatMap(Long sessionId) {
        if (!cacheEnabled || sessionId == null) {
            return Optional.empty();
        }
        try {
            List<String> values = redisTemplate.opsForValue()
                    .multiGet(List.of(layoutKey(sessionId), availabilityKey(sessionId)));
            if (values == null || values.size() != 2 || values.get(0) == null || values.get(1) == null) {
                return Optional.empty();
            }
            CachedSeatLayout layout = objectMapper.readValue(values.get(0), CachedSeatLayout.class);
            CachedSeatAvailability availability = objectMapper.readValue(values.get(1), CachedSeatAvailability.class);
            if (!isValidSnapshot(layout, availability)) {
                log.warn("座位图缓存版本或长度校验不通过，视为 miss: sessionId={}", sessionId);
                return Optional.empty();
            }
            return Optional.of(new CompactSeatMapResponse(
                    LAYOUT_VERSION,
                    availability.seatCount(),
                    availability.asOf(),
                    availability.availability(),
                    layout.items()
            ));
        } catch (Exception ex) {
            log.warn("读取座位图 Redis 缓存失败，将走受控回源: sessionId={}, reason={}", sessionId, ex.getMessage());
            return Optional.empty();
        }
    }

    /** 将完整座位图快照写入 Redis（静态布局 24h TTL + 动态位图 3s TTL）。 */
    public boolean putSnapshot(Long sessionId, CompactSeatMapResponse response) {
        if (!cacheEnabled || sessionId == null || response == null) {
            return false;
        }
        try {
            CachedSeatLayout layout = new CachedSeatLayout(LAYOUT_VERSION, response.layout());
            CachedSeatAvailability availability = new CachedSeatAvailability(
                    LAYOUT_VERSION,
                    response.seatCount(),
                    response.asOf(),
                    response.availability()
            );
            String layoutJson = objectMapper.writeValueAsString(layout);
            String availabilityJson = objectMapper.writeValueAsString(availability);
            redisTemplate.opsForValue().set(layoutKey(sessionId), layoutJson, layoutTtl);
            redisTemplate.opsForValue().set(availabilityKey(sessionId), availabilityJson, availabilityTtl);
            return true;
        } catch (Exception ex) {
            log.warn("写入座位图 Redis 缓存失败: sessionId={}, reason={}", sessionId, ex.getMessage());
            return false;
        }
    }

    /** 在库存变更事务真正提交之后同步失效本机 L1 缓存与 Redis 动态可售位图；若事务回滚则不会触发失效。 */
    public void evictAvailabilityAfterCommit(Long sessionId) {
        boolean localEnabled = localSeatMapCache != null && localSeatMapCache.isEnabled();
        if ((!cacheEnabled && !localEnabled) || sessionId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteAvailabilityQuietly(sessionId);
                }
            });
        } else {
            deleteAvailabilityQuietly(sessionId);
        }
    }

    private void deleteAvailabilityQuietly(Long sessionId) {
        if (localSeatMapCache != null) {
            localSeatMapCache.invalidate(sessionId);
        }
        if (!cacheEnabled) {
            return;
        }
        try {
            redisTemplate.delete(availabilityKey(sessionId));
        } catch (Exception ex) {
            log.warn("事务提交后失效座位图动态位图失败（将由短 TTL 收敛）: sessionId={}, reason={}",
                    sessionId, ex.getMessage());
        }
    }

    private boolean isValidSnapshot(CachedSeatLayout layout, CachedSeatAvailability availability) {
        if (layout == null || availability == null) {
            return false;
        }
        if (layout.version() != LAYOUT_VERSION || availability.version() != LAYOUT_VERSION) {
            return false;
        }
        if (layout.items() == null || availability.asOf() == null || availability.availability() == null) {
            return false;
        }
        int seatCount = availability.seatCount();
        if (seatCount != layout.items().size()) {
            return false;
        }
        if (seatCount == 0) {
            return availability.availability().isEmpty();
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(availability.availability());
            return decoded.length == (seatCount + 7) / 8;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public record CachedSeatLayout(int version, List<CompactSeatMapResponse.SeatLayoutItem> items) {
    }

    public record CachedSeatAvailability(int version, int seatCount, Instant asOf, String availability) {
    }
}
