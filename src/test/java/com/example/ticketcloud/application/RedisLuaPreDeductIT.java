package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.inventory.cache.RedisInventoryPreDeductService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 验证热门场次 Redis + Lua 原子预扣、取消/失败回滚以及 Redis 宕机降级 MySQL 兜底（TASK-16C）。 */
@SpringBootTest
class RedisLuaPreDeductIT {

    @MockitoBean
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private RedisInventoryPreDeductService preDeductService;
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

    private final Map<String, Map<String, String>> redisHashes = new ConcurrentHashMap<>();
    private final Object luaAtomicLock = new Object();
    private final AtomicBoolean redisDown = new AtomicBoolean(false);
    private final AtomicInteger luaAllowedCount = new AtomicInteger(0);
    private final AtomicInteger luaRejectedCount = new AtomicInteger(0);

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUpRedisEmulator() {
        redisHashes.clear();
        redisDown.set(false);
        luaAllowedCount.set(0);
        luaRejectedCount.set(0);

        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);

        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(stringRedisTemplate.opsForHash()).thenReturn(hashOps);

        doAnswer(inv -> {
            if (redisDown.get()) {
                throw new DataAccessResourceFailureException("Simulated Redis outage");
            }
            String key = inv.getArgument(0);
            Map<Object, Object> entries = inv.getArgument(1);
            synchronized (luaAtomicLock) {
                Map<String, String> target = redisHashes.computeIfAbsent(key, k -> new HashMap<>());
                entries.forEach((k, v) -> target.put(String.valueOf(k), String.valueOf(v)));
            }
            return null;
        }).when(hashOps).putAll(anyString(), anyMap());

        when(stringRedisTemplate.expire(anyString(), any(Duration.class))).thenReturn(true);

        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenAnswer(inv -> {
            if (redisDown.get()) {
                throw new DataAccessResourceFailureException("Simulated Redis outage");
            }
            RedisScript<Long> script = inv.getArgument(0);
            List<String> keys = inv.getArgument(1);
            Object[] raw = inv.getArguments();
            Object[] args = Arrays.copyOfRange(raw, 2, raw.length);
            String luaText = script.getScriptAsString();

            synchronized (luaAtomicLock) {
                if (luaText.contains("preheated")) {
                    // pre_deduct_seats.lua 原子语义
                    Map<String, String> stock = redisHashes.get(keys.get(0));
                    Map<String, String> meta = redisHashes.get(keys.get(1));
                    if (meta == null || !"1".equals(meta.get("preheated"))) {
                        return 0L;
                    }
                    if (!"PUBLISHED".equals(meta.get("status"))) {
                        luaRejectedCount.incrementAndGet();
                        return -3L;
                    }
                    String userId = String.valueOf(args[0]);
                    int seatCount = Integer.parseInt(String.valueOf(args[1]));
                    int maxBuyLimit = Integer.parseInt(meta.getOrDefault("maxBuyLimit", "0"));
                    Map<String, String> quota = redisHashes.computeIfAbsent(keys.get(2), k -> new HashMap<>());
                    int used = Integer.parseInt(quota.getOrDefault(userId, "0"));
                    if (used + seatCount > maxBuyLimit) {
                        luaRejectedCount.incrementAndGet();
                        return -2L;
                    }
                    for (int i = 2; i < args.length; i++) {
                        String seatId = String.valueOf(args[i]);
                        if (stock == null || !"1".equals(stock.get(seatId))) {
                            luaRejectedCount.incrementAndGet();
                            return -1L;
                        }
                    }
                    for (int i = 2; i < args.length; i++) {
                        stock.put(String.valueOf(args[i]), "0");
                    }
                    quota.put(userId, String.valueOf(used + seatCount));
                    luaAllowedCount.incrementAndGet();
                    return 1L;
                } else {
                    // rollback_pre_deduct.lua 原子语义
                    Map<String, String> stock = redisHashes.get(keys.get(0));
                    if (stock == null) {
                        return 0L;
                    }
                    String userId = String.valueOf(args[0]);
                    int seatCount = Integer.parseInt(String.valueOf(args[1]));
                    for (int i = 2; i < args.length; i++) {
                        String seatId = String.valueOf(args[i]);
                        if (stock.containsKey(seatId)) {
                            stock.put(seatId, "1");
                        }
                    }
                    Map<String, String> quota = redisHashes.computeIfAbsent(keys.get(1), k -> new HashMap<>());
                    int used = Integer.parseInt(quota.getOrDefault(userId, "0"));
                    quota.put(userId, String.valueOf(Math.max(0, used - seatCount)));
                    return 1L;
                }
            }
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

    private TicketSession createPublishedSession(int seatCount, int maxBuyLimit) {
        TicketShow show = ticketShowService.create("Lua预扣测试演出", "热门测试", null);
        createdShowIds.add(show.getId());
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        TicketSession session = ticketSessionService.create(
                show.getId(), "秒杀主厅", now.plus(5, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS), now.plus(4, ChronoUnit.DAYS), maxBuyLimit);
        createdSessionIds.add(session.getId());

        List<TicketSessionSeat> seats = new ArrayList<>();
        for (int i = 1; i <= seatCount; i++) {
            TicketSessionSeat s = new TicketSessionSeat();
            s.setZoneCode("A");
            s.setZoneName("内场");
            s.setRowNo(1);
            s.setSegmentNo(1);
            s.setPositionNo(i);
            s.setSeatLabel("A1-" + i);
            s.setPrice(new BigDecimal("299.00"));
            seats.add(s);
        }
        seatInitializationService.initialize(session.getId(), seats);
        sessionPublicationService.publish(session.getId());
        return session;
    }

    private AppUser registerUser() {
        AppUser user = registrationService.register("lua_" + UUID.randomUUID().toString().substring(0, 8), "password123");
        createdUserIds.add(user.getId());
        return user;
    }

    @Test
    void fiftyConcurrentRequestsForSameSeatShouldOnlyAllowOneIntoMysql() throws Exception {
        TicketSession session = createPublishedSession(1, 2);
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(session.getId());
        seatMapService.preheatSession(session.getId());

        int threads = 50;
        List<AppUser> users = new ArrayList<>(threads);
        for (int i = 0; i < threads; i++) {
            users.add(registerUser());
        }

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger seatUnavailable = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (AppUser user : users) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    orderPlacementService.placeManualOrder(
                            user.getId(),
                            session.getId().toString(),
                            List.of(seats.get(0).getId().toString()),
                            UUID.randomUUID().toString()
                    );
                    success.incrementAndGet();
                } catch (BusinessConflictException ex) {
                    assertEquals(ErrorCode.SEAT_UNAVAILABLE, ex.getErrorCode());
                    seatUnavailable.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail("线程被中断");
                }
            }));
        }

        ready.await();
        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertEquals(1, success.get());
        assertEquals(49, seatUnavailable.get());
        assertEquals(1, luaAllowedCount.get(), "Lua 仅应放行 1 个请求进入 MySQL");
        assertEquals(49, luaRejectedCount.get(), "其余 49 个请求应在 Redis 层直接拦截");
    }

    @Test
    void cancelAndRedisOutageShouldRestoreStockAndFallbackSafely() {
        TicketSession session = createPublishedSession(2, 1);
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(session.getId());
        seatMapService.preheatSession(session.getId());

        AppUser user1 = registerUser();
        AppUser user2 = registerUser();

        // 1. user1 成功抢占第 0 座（限购 1 张）
        OrderPlacementResult order1 = orderPlacementService.placeManualOrder(
                user1.getId(), session.getId().toString(),
                List.of(seats.get(0).getId().toString()), UUID.randomUUID().toString());

        // 2. user1 再买第 1 座被 Lua 拦截 QUOTA_EXCEEDED
        BusinessConflictException quotaEx = assertThrows(BusinessConflictException.class, () ->
                orderPlacementService.placeManualOrder(
                        user1.getId(), session.getId().toString(),
                        List.of(seats.get(1).getId().toString()), UUID.randomUUID().toString()));
        assertEquals(ErrorCode.QUOTA_EXCEEDED, quotaEx.getErrorCode());

        // 3. user1 取消订单 -> afterCommit 恢复 Redis 座位与额度，user2 可成功买下第 0 座
        orderCancellationService.cancel(order1.order().getId(), user1.getId());
        assertEquals("1", redisHashes.get(preDeductService.stockKey(session.getId())).get(seats.get(0).getId().toString()));

        OrderPlacementResult order2 = orderPlacementService.placeManualOrder(
                user2.getId(), session.getId().toString(),
                List.of(seats.get(0).getId().toString()), UUID.randomUUID().toString());
        assertTrue(order2.created());

        // 4. 模拟 Redis 宕机：降级直连 MySQL 事务，user1 仍可买下剩余第 1 座
        redisDown.set(true);
        OrderPlacementResult fallbackOrder = orderPlacementService.placeManualOrder(
                user1.getId(), session.getId().toString(),
                List.of(seats.get(1).getId().toString()), UUID.randomUUID().toString());
        assertTrue(fallbackOrder.created());
    }
}
