package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.resilience.SentinelGuard;
import com.example.ticketcloud.common.resilience.SentinelRuleConfig;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.cache.LocalSeatMapCache;
import com.example.ticketcloud.inventory.cache.RedisInventoryPreDeductService;
import com.example.ticketcloud.inventory.cache.RedisSeatMapCache;
import com.example.ticketcloud.inventory.cache.RedissonClientHolder;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.web.dto.CompactSeatMapResponse;
import com.example.ticketcloud.web.dto.PreheatSessionResponse;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** 构建紧凑座位图（静态布局 + LSB-first Base64 可售位图），集成 Redis/Redisson 缓存与受控回源。 */
@Service
public class SeatMapService {

    private static final Logger log = LoggerFactory.getLogger(SeatMapService.class);
    public static final int LAYOUT_VERSION = 1;

    private final SeatQueryService seatQueryService;
    private final TicketSessionService ticketSessionService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final DatabaseTimeService databaseTimeService;
    private final LocalSeatMapCache localSeatMapCache;
    private final RedisSeatMapCache redisSeatMapCache;
    private final RedisInventoryPreDeductService redisInventoryPreDeductService;
    private final RedissonClientHolder redissonClientHolder;
    private final SentinelGuard sentinelGuard;

    private final int perSessionPermits;
    private final long acquireTimeoutMs;
    private final Semaphore globalFallbackSemaphore;
    private final ConcurrentHashMap<Long, Semaphore> sessionSemaphores = new ConcurrentHashMap<>();

    @Autowired
    public SeatMapService(
            SeatQueryService seatQueryService,
            TicketSessionService ticketSessionService,
            TicketSessionSeatService ticketSessionSeatService,
            DatabaseTimeService databaseTimeService,
            LocalSeatMapCache localSeatMapCache,
            RedisSeatMapCache redisSeatMapCache,
            RedisInventoryPreDeductService redisInventoryPreDeductService,
            RedissonClientHolder redissonClientHolder,
            SentinelGuard sentinelGuard,
            @Value("${ticket.seat-map.fallback.per-session-permits:4}") int perSessionPermits,
            @Value("${ticket.seat-map.fallback.global-permits:32}") int globalPermits,
            @Value("${ticket.seat-map.fallback.acquire-timeout-ms:200}") long acquireTimeoutMs) {
        this.seatQueryService = seatQueryService;
        this.ticketSessionService = ticketSessionService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.databaseTimeService = databaseTimeService;
        this.localSeatMapCache = localSeatMapCache;
        this.redisSeatMapCache = redisSeatMapCache;
        this.redisInventoryPreDeductService = redisInventoryPreDeductService;
        this.redissonClientHolder = redissonClientHolder;
        this.sentinelGuard = sentinelGuard;
        this.perSessionPermits = Math.max(1, perSessionPermits);
        this.acquireTimeoutMs = Math.max(10L, acquireTimeoutMs);
        this.globalFallbackSemaphore = new Semaphore(Math.max(1, globalPermits));
    }

    /** 供纯单元测试直接验证位图编码逻辑的精简构造器。 */
    SeatMapService(
            SeatQueryService seatQueryService,
            TicketSessionService ticketSessionService,
            TicketSessionSeatService ticketSessionSeatService,
            DatabaseTimeService databaseTimeService) {
        this(seatQueryService, ticketSessionService, ticketSessionSeatService, databaseTimeService,
                null, null, null, null, null, 4, 32, 200L);
    }

    /** 将按 seat_offset 升序排列的座位列表编码为低位优先（LSB-first）Base64 可售位图。 */
    public String encodeAvailabilityBitmap(List<TicketSessionSeat> orderedSeats) {
        if (orderedSeats == null || orderedSeats.isEmpty()) {
            return "";
        }
        int seatCount = orderedSeats.size();
        byte[] bitmap = new byte[(seatCount + 7) / 8];
        for (int i = 0; i < seatCount; i++) {
            TicketSessionSeat seat = orderedSeats.get(i);
            if (seat == null || seat.getSeatOffset() == null || seat.getSeatOffset() != i) {
                throw new BusinessConflictException("场次座位偏移量不连续，不支持紧凑格式", ErrorCode.STATE_CONFLICT);
            }
            if ("AVAILABLE".equals(seat.getStatus())) {
                bitmap[i / 8] |= (byte) (1 << (i % 8));
            }
        }
        return Base64.getEncoder().encodeToString(bitmap);
    }

    /** 查询对外可见场次的紧凑座位图：依次读取 Caffeine L1 → Redis L2 → 受控回源 MySQL。 */
    public CompactSeatMapResponse getCompactPublicSeatMap(Long sessionId) {
        TicketSession session = ticketSessionService.findById(sessionId);
        if (session == null || (!"PUBLISHED".equals(session.getStatus()) && !"STOPPED".equals(session.getStatus()))) {
            return null;
        }

        if (localSeatMapCache != null) {
            Optional<CompactSeatMapResponse> localCached = localSeatMapCache.get(sessionId);
            if (localCached.isPresent()) {
                return localCached.get();
            }
        }

        if (redisSeatMapCache != null) {
            Optional<CompactSeatMapResponse> cached = redisSeatMapCache.getCompactSeatMap(sessionId);
            if (cached.isPresent()) {
                if (localSeatMapCache != null) {
                    localSeatMapCache.put(sessionId, cached.get());
                }
                return cached.get();
            }
        }

        return rebuildWithBoundedFallback(sessionId);
    }

    /** 校验并预热已发布或已停售场次的座位布局与热门预扣库存到 Redis（API-23）。 */
    public PreheatSessionResponse preheatSession(Long sessionId) {
        TicketSession session = ticketSessionService.findById(sessionId);
        if (session == null) {
            return null;
        }
        if (!"PUBLISHED".equals(session.getStatus()) && !"STOPPED".equals(session.getStatus())) {
            throw new BusinessConflictException("仅已发布或已停售场次允许预热", ErrorCode.STATE_CONFLICT);
        }
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(sessionId);
        Instant asOf = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        String availability = encodeAvailabilityBitmap(seats);
        CompactSeatMapResponse snapshot = new CompactSeatMapResponse(
                LAYOUT_VERSION, seats.size(), asOf, availability, toLayoutItems(seats));

        if (redisSeatMapCache != null && redisSeatMapCache.isCacheEnabled()) {
            boolean written = redisSeatMapCache.putSnapshot(sessionId, snapshot);
            if (!written) {
                throw new BusinessConflictException("缓存服务暂不可用", ErrorCode.CACHE_UNAVAILABLE);
            }
            if (redisInventoryPreDeductService != null) {
                redisInventoryPreDeductService.preheatStock(session, seats);
            }
        }
        if (localSeatMapCache != null) {
            localSeatMapCache.put(sessionId, snapshot);
        }
        return new PreheatSessionResponse(sessionId.toString(), LAYOUT_VERSION, snapshot.seatCount());
    }

    private CompactSeatMapResponse rebuildWithBoundedFallback(Long sessionId) {
        Semaphore sessionSemaphore = sessionSemaphores.computeIfAbsent(
                sessionId, ignored -> new Semaphore(perSessionPermits));

        boolean globalAcquired = false;
        boolean sessionAcquired = false;
        RLock distributedLock = null;
        boolean distributedLocked = false;

        try {
            globalAcquired = globalFallbackSemaphore.tryAcquire(acquireTimeoutMs, TimeUnit.MILLISECONDS);
            if (!globalAcquired) {
                throw new BusinessConflictException("座位图查询过载，请稍后重试", ErrorCode.TEMPORARILY_UNAVAILABLE);
            }
            sessionAcquired = sessionSemaphore.tryAcquire(acquireTimeoutMs, TimeUnit.MILLISECONDS);
            if (!sessionAcquired) {
                throw new BusinessConflictException("当前场次查询繁忙，请稍后重试", ErrorCode.TEMPORARILY_UNAVAILABLE);
            }

            if (redissonClientHolder != null) {
                Optional<RedissonClient> redissonOpt = redissonClientHolder.getClient();
                if (redissonOpt.isPresent()) {
                    try {
                        distributedLock = redissonOpt.get().getLock("ticket:v1:session:" + sessionId + ":rebuild-lock");
                        distributedLocked = distributedLock.tryLock(acquireTimeoutMs, 5000, TimeUnit.MILLISECONDS);
                    } catch (Exception ex) {
                        log.warn("Redisson 回源锁获取异常，回退本地信号量继续回源: sessionId={}, reason={}",
                                sessionId, ex.getMessage());
                    }
                }
            }

            // 拿到回源许可/分布式锁后二次检查 L1 与 L2 缓存，避免惊群重复查库
            if (localSeatMapCache != null) {
                Optional<CompactSeatMapResponse> localRecheck = localSeatMapCache.get(sessionId);
                if (localRecheck.isPresent()) {
                    return localRecheck.get();
                }
            }
            if (redisSeatMapCache != null) {
                Optional<CompactSeatMapResponse> recheck = redisSeatMapCache.getCompactSeatMap(sessionId);
                if (recheck.isPresent()) {
                    if (localSeatMapCache != null) {
                        localSeatMapCache.put(sessionId, recheck.get());
                    }
                    return recheck.get();
                }
            }

            CompactSeatMapResponse snapshot = (sentinelGuard != null)
                    ? sentinelGuard.execute(
                            SentinelRuleConfig.RESOURCE_SEAT_MAP_FALLBACK,
                            () -> loadSnapshotFromDatabase(sessionId))
                    : loadSnapshotFromDatabase(sessionId);
            if (redisSeatMapCache != null) {
                redisSeatMapCache.putSnapshot(sessionId, snapshot);
            }
            if (localSeatMapCache != null) {
                localSeatMapCache.put(sessionId, snapshot);
            }
            return snapshot;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessConflictException("座位图回源被中断，请稍后重试", ErrorCode.TEMPORARILY_UNAVAILABLE);
        } finally {
            if (distributedLocked && distributedLock != null) {
                try {
                    if (distributedLock.isHeldByCurrentThread()) {
                        distributedLock.unlock();
                    }
                } catch (Exception ex) {
                    log.warn("释放 Redisson 回源锁失败: sessionId={}, reason={}", sessionId, ex.getMessage());
                }
            }
            if (sessionAcquired) {
                sessionSemaphore.release();
            }
            if (globalAcquired) {
                globalFallbackSemaphore.release();
            }
        }
    }

    private CompactSeatMapResponse loadSnapshotFromDatabase(Long sessionId) {
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(sessionId);
        Instant asOf = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        String availability = encodeAvailabilityBitmap(seats);
        List<CompactSeatMapResponse.SeatLayoutItem> layout = toLayoutItems(seats);
        return new CompactSeatMapResponse(LAYOUT_VERSION, seats.size(), asOf, availability, layout);
    }

    private List<CompactSeatMapResponse.SeatLayoutItem> toLayoutItems(List<TicketSessionSeat> seats) {
        List<CompactSeatMapResponse.SeatLayoutItem> items = new ArrayList<>(seats.size());
        for (TicketSessionSeat seat : seats) {
            items.add(new CompactSeatMapResponse.SeatLayoutItem(
                    seat.getId().toString(),
                    seat.getZoneCode(),
                    seat.getZoneName(),
                    seat.getRowNo(),
                    seat.getSegmentNo(),
                    seat.getPositionNo(),
                    seat.getSeatOffset(),
                    seat.getSeatLabel(),
                    seat.getPrice().toPlainString()
            ));
        }
        return items;
    }
}
