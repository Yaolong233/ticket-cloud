package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证自动连座下单、幂等归一化与并发防超卖（TASK-14）。 */
@SpringBootTest
@AutoConfigureMockMvc
class AutoOrderIT {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RegistrationService registrationService;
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
    private OrderPlacementService orderPlacementService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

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

    private TicketSession createPublishedSessionWithZoneSeats(int cols) {
        TicketShow show = ticketShowService.create("自动连座测试演出", "测试", null);
        createdShowIds.add(show.getId());
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        TicketSession session = ticketSessionService.create(
                show.getId(), "测试厅", now.plus(5, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS), now.plus(4, ChronoUnit.DAYS), 4);
        createdSessionIds.add(session.getId());

        List<TicketSessionSeat> seats = new ArrayList<>();
        for (int c = 1; c <= cols; c++) {
            TicketSessionSeat s = new TicketSessionSeat();
            s.setZoneCode("A");
            s.setZoneName("A区");
            s.setRowNo(1);
            s.setSegmentNo(1);
            s.setPositionNo(c);
            s.setSeatLabel("A1-" + c);
            s.setPrice(new BigDecimal("100.00"));
            seats.add(s);
        }
        seatInitializationService.initialize(session.getId(), seats);
        sessionPublicationService.publish(session.getId());
        return session;
    }

    private AppUser registerUser() {
        AppUser user = registrationService.register("auto_" + UUID.randomUUID().toString().substring(0, 8), "password123");
        createdUserIds.add(user.getId());
        return user;
    }

    private String fetchCsrf(MockHttpSession httpSession) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/auth/csrf").session(httpSession))
                .andExpect(status().isOk())
                .andReturn();
        Matcher m = TOKEN_PATTERN.matcher(res.getResponse().getContentAsString());
        assertTrue(m.find());
        return m.group(1);
    }

    private MockHttpSession loginUser(AppUser user) throws Exception {
        MockHttpSession httpSession = new MockHttpSession();
        String csrf = fetchCsrf(httpSession);
        mockMvc.perform(post("/api/v1/auth/login")
                        .session(httpSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", user.getUsername())
                        .param("password", "password123"))
                .andExpect(status().isOk());
        return httpSession;
    }

    @Test
    void httpShouldRejectInvalidModeCombinationsAndSupportCaseInsensitiveIdempotency() throws Exception {
        TicketSession session = createPublishedSessionWithZoneSeats(4);
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(session.getId());
        AppUser user = registerUser();
        MockHttpSession httpSession = loginUser(user);
        String csrf = fetchCsrf(httpSession);

        // 1. 同时传 seatIds 和 autoSelect -> 400 INVALID_ARGUMENT
        mockMvc.perform(post("/api/v1/orders")
                        .session(httpSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + session.getId() + "\",\"seatIds\":[\"" + seats.get(0).getId() + "\"],\"autoSelect\":{\"zoneCode\":\"A\",\"count\":2}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"));

        // 2. 两者都不传 -> 400 INVALID_ARGUMENT
        mockMvc.perform(post("/api/v1/orders")
                        .session(httpSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + session.getId() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"));

        // 3. 传小写 "a" 下单 -> 201
        String idemKey = UUID.randomUUID().toString();
        MvcResult createdRes = mockMvc.perform(post("/api/v1/orders")
                        .session(httpSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + session.getId() + "\",\"autoSelect\":{\"zoneCode\":\" a \",\"count\":2}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seatCount").value(2))
                .andExpect(jsonPath("$.totalAmount").value("200.00"))
                .andReturn();

        // 4. 传大写 "A" 同幂等键重试 -> 200 返回同一订单
        MvcResult retryRes = mockMvc.perform(post("/api/v1/orders")
                        .session(httpSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + session.getId() + "\",\"autoSelect\":{\"zoneCode\":\"A\",\"count\":2}}"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(createdRes.getResponse().getContentAsString(), retryRes.getResponse().getContentAsString());

        // 5. 同幂等键修改 count -> 409 IDEMPOTENCY_CONFLICT
        mockMvc.perform(post("/api/v1/orders")
                        .session(httpSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + session.getId() + "\",\"autoSelect\":{\"zoneCode\":\"A\",\"count\":3}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void concurrentAutoAndManualOrdersShouldNeverOversellOrDeadlock() throws Exception {
        // 准备 6 个连续座位：最多可供 3 笔 2 连座（或手选+自动混合抢占）
        TicketSession session = createPublishedSessionWithZoneSeats(6);
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(session.getId());

        int threadCount = 10;
        List<AppUser> users = new ArrayList<>();
        for (int i = 0; i < threadCount; i++) {
            users.add(registerUser());
        }

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            final int idx = i;
            final AppUser u = users.get(i);
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    if (idx < 2) {
                        // 前 2 个线程手动抢前 2 个座
                        orderPlacementService.placeManualOrder(
                                u.getId(),
                                session.getId().toString(),
                                List.of(seats.get(0).getId().toString(), seats.get(1).getId().toString()),
                                UUID.randomUUID().toString()
                        );
                    } else {
                        // 后 8 个线程自动连座抢 2 张
                        orderPlacementService.placeAutoOrder(
                                u.getId(),
                                session.getId().toString(),
                                "A",
                                2,
                                UUID.randomUUID().toString()
                        );
                    }
                    successCount.incrementAndGet();
                } catch (BusinessConflictException ex) {
                    assertEquals(ErrorCode.SEAT_UNAVAILABLE, ex.getErrorCode());
                    conflictCount.incrementAndGet();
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

        // 6 个座位，每单 2 张，总成功数必为 3，且所有 6 个座位均被唯一占用、无重复分座
        assertEquals(3, successCount.get(), "6 座按 2 张连座应恰好成功 3 单");
        assertEquals(threadCount - 3, conflictCount.get(), "其余线程应全部收到 SEAT_UNAVAILABLE");

        Integer heldSeats = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ticket_session_seat WHERE session_id = ? AND status = 'HELD' AND current_order_id IS NOT NULL",
                Integer.class, session.getId());
        Integer distinctOrders = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT current_order_id) FROM ticket_session_seat WHERE session_id = ? AND status = 'HELD'",
                Integer.class, session.getId());
        assertEquals(6, heldSeats);
        assertEquals(3, distinctOrders);
    }
}
