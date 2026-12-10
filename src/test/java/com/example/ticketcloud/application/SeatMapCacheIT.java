package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.inventory.cache.RedisSeatMapCache;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.web.dto.CompactSeatMapResponse;
import com.example.ticketcloud.web.dto.PreheatSessionResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 验证 Redis 座位图缓存读写、afterCommit 失效、回滚不失效及 Redis 故障受控回源（TASK-16）。 */
@SpringBootTest
class SeatMapCacheIT {

    @MockitoBean
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private RedisSeatMapCache redisSeatMapCache;
    @Autowired
    private SeatMapService seatMapService;
    @Autowired
    private TicketShowService ticketShowService;
    @Autowired
    private TicketSessionService ticketSessionService;
    @Autowired
    private SeatInitializationService seatInitializationService;
    @Autowired
    private SessionPublicationService sessionPublicationService;
    @Autowired
    private TicketSessionSeatService ticketSessionSeatService;
    @Autowired
    private RegistrationService registrationService;
    @Autowired
    private OrderPlacementService orderPlacementService;
    @Autowired
    private OrderCancellationService orderCancellationService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final Map<String, String> fakeRedis = new ConcurrentHashMap<>();
    private final AtomicBoolean redisDown = new AtomicBoolean(false);
    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUpRedisMock() {
        fakeRedis.clear();
        redisDown.set(false);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);

        when(valueOps.multiGet(any(Collection.class))).thenAnswer(inv -> {
            if (redisDown.get()) {
                throw new DataAccessResourceFailureException("Simulated Redis outage");
            }
            Collection<String> keys = inv.getArgument(0);
            List<String> result = new ArrayList<>(keys.size());
            for (String k : keys) {
                result.add(fakeRedis.get(k));
            }
            return result;
        });

        doAnswer(inv -> {
            if (redisDown.get()) {
                throw new DataAccessResourceFailureException("Simulated Redis outage");
            }
            String key = inv.getArgument(0);
            String val = inv.getArgument(1);
            fakeRedis.put(key, val);
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));

        when(stringRedisTemplate.delete(anyString())).thenAnswer(inv -> {
            if (redisDown.get()) {
                throw new DataAccessResourceFailureException("Simulated Redis outage");
            }
            String key = inv.getArgument(0);
            return fakeRedis.remove(key) != null;
        });
    }

    @AfterEach
    void cleanUp() {
        for (Long sessionId : createdSessionIds) {
            jdbcTemplate.update("DELETE FROM ticket_order_item WHERE order_id IN (SELECT id FROM ticket_order WHERE session_id = ?)", sessionId);
            jdbcTemplate.update("UPDATE ticket_session_seat SET status = 'AVAILABLE', current_order_id = NULL, hold_until = NULL WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM ticket_order WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM ticket_user_quota WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM ticket_session_seat WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM ticket_session WHERE id = ?", sessionId);
        }
        for (Long showId : createdShowIds) {
            jdbcTemplate.update("DELETE FROM ticket_show WHERE id = ?", showId);
        }
        for (Long userId : createdUserIds) {
            jdbcTemplate.update("DELETE FROM app_user WHERE id = ?", userId);
        }
        createdSessionIds.clear();
        createdShowIds.clear();
        createdUserIds.clear();
    }

    private TicketSession createPublishedSession(int seatCount) {
        TicketShow show = ticketShowService.create("缓存测试演出", "描述", null);
        createdShowIds.add(show.getId());
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        TicketSession session = ticketSessionService.create(
                show.getId(), "缓存厅", now.plus(5, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS), now.plus(4, ChronoUnit.DAYS), 4);
        createdSessionIds.add(session.getId());

        List<TicketSessionSeat> seats = new ArrayList<>();
        for (int i = 1; i <= seatCount; i++) {
            TicketSessionSeat s = new TicketSessionSeat();
            s.setZoneCode("A");
            s.setZoneName("A区");
            s.setRowNo(1);
            s.setSegmentNo(1);
            s.setPositionNo(i);
            s.setSeatLabel("A1-" + i);
            s.setPrice(new BigDecimal("120.00"));
            seats.add(s);
        }
        seatInitializationService.initialize(session.getId(), seats);
        sessionPublicationService.publish(session.getId());
        return session;
    }

    private AppUser registerUser() {
        AppUser user = registrationService.register("cache_" + UUID.randomUUID().toString().substring(0, 8), "password123");
        createdUserIds.add(user.getId());
        return user;
    }

    @Test
    void commitShouldEvictAvailabilityAndRollbackShouldNotEvict() {
        TicketSession session = createPublishedSession(2);
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(session.getId());
        AppUser user = registerUser();

        // 1. 预热缓存：2 个座位均 AVAILABLE -> 0x03 -> "Aw=="
        PreheatSessionResponse preheat = seatMapService.preheatSession(session.getId());
        assertEquals(2, preheat.seatCount());
        assertTrue(fakeRedis.containsKey(redisSeatMapCache.layoutKey(session.getId())));
        assertTrue(fakeRedis.containsKey(redisSeatMapCache.availabilityKey(session.getId())));

        CompactSeatMapResponse beforeOrder = seatMapService.getCompactPublicSeatMap(session.getId());
        assertEquals("Aw==", beforeOrder.availability());

        // 2. 下单提交占用第 0 座 -> afterCommit 删除动态位图 Key
        OrderPlacementResult placed = orderPlacementService.placeManualOrder(
                user.getId(), session.getId().toString(),
                List.of(seats.get(0).getId().toString()), UUID.randomUUID().toString());
        assertFalse(fakeRedis.containsKey(redisSeatMapCache.availabilityKey(session.getId())));

        // 再次查询回源重建：仅第 1 座可售 -> 0x02 -> "Ag=="
        CompactSeatMapResponse afterOrder = seatMapService.getCompactPublicSeatMap(session.getId());
        assertEquals("Ag==", afterOrder.availability());
        assertTrue(fakeRedis.containsKey(redisSeatMapCache.availabilityKey(session.getId())));

        // 3. 制造下单回滚（抢已被占的第 0 座）-> 绝不触发 afterCommit 失效
        String availabilityBeforeRollback = fakeRedis.get(redisSeatMapCache.availabilityKey(session.getId()));
        assertThrows(BusinessConflictException.class, () -> orderPlacementService.placeManualOrder(
                user.getId(), session.getId().toString(),
                List.of(seats.get(0).getId().toString()), UUID.randomUUID().toString()));
        assertEquals(availabilityBeforeRollback, fakeRedis.get(redisSeatMapCache.availabilityKey(session.getId())));

        // 4. 取消订单提交 -> afterCommit 再次失效，重查恢复 "Aw=="
        orderCancellationService.cancel(placed.order().getId(), user.getId());
        assertFalse(fakeRedis.containsKey(redisSeatMapCache.availabilityKey(session.getId())));
        assertEquals("Aw==", seatMapService.getCompactPublicSeatMap(session.getId()).availability());
    }

    @Test
    void corruptedCacheAndRedisOutageShouldFallbackSafelyToDatabase() {
        TicketSession session = createPublishedSession(2);

        // 1. 写入损坏缓存 -> 被识别为 miss 并安全回源 MySQL
        fakeRedis.put(redisSeatMapCache.layoutKey(session.getId()), "{bad-json");
        fakeRedis.put(redisSeatMapCache.availabilityKey(session.getId()), "{bad-json");
        CompactSeatMapResponse recovered = seatMapService.getCompactPublicSeatMap(session.getId());
        assertEquals("Aw==", recovered.availability());

        // 2. 模拟 Redis 宕机：查询仍能受控回源 MySQL，预热返回 503 CACHE_UNAVAILABLE
        redisDown.set(true);
        CompactSeatMapResponse fallbackRes = seatMapService.getCompactPublicSeatMap(session.getId());
        assertEquals("Aw==", fallbackRes.availability());

        BusinessConflictException preheatEx = assertThrows(
                BusinessConflictException.class,
                () -> seatMapService.preheatSession(session.getId()));
        assertEquals(ErrorCode.CACHE_UNAVAILABLE, preheatEx.getErrorCode());
    }
}
