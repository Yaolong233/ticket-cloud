package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.waitlist.mapper.TicketWaitlistMapper;
import com.example.ticketcloud.waitlist.model.TicketWaitlist;
import com.example.ticketcloud.waitlist.service.WaitlistService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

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

import static org.junit.jupiter.api.Assertions.*;

/** 验证单条候补撮合兑现、并发防重复兑现、永久/暂时限购区分与停售终止（TASK-20）。 */
@SpringBootTest
class WaitlistMatchingIT {

    @Autowired
    private WaitlistMatchingService waitlistMatchingService;
    @Autowired
    private WaitlistService waitlistService;
    @Autowired
    private TicketWaitlistMapper ticketWaitlistMapper;
    @Autowired
    private TicketShowService ticketShowService;
    @Autowired
    private TicketSessionService ticketSessionService;
    @Autowired
    private SeatInitializationService seatInitializationService;
    @Autowired
    private SessionPublicationService sessionPublicationService;
    @Autowired
    private SessionStopSaleService sessionStopSaleService;
    @Autowired
    private TicketSessionSeatService ticketSessionSeatService;
    @Autowired
    private RegistrationService registrationService;
    @Autowired
    private OrderPlacementService orderPlacementService;
    @Autowired
    private OrderPaymentService orderPaymentService;
    @Autowired
    private OrderCancellationService orderCancellationService;
    @Autowired
    private TicketOrderService ticketOrderService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long sessionId : createdSessionIds) {
            jdbcTemplate.update("DELETE FROM ticket_waitlist WHERE session_id = ?", sessionId);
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
        TicketShow show = ticketShowService.create("候补撮合测试演出", "描述", null);
        createdShowIds.add(show.getId());
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        TicketSession session = ticketSessionService.create(
                show.getId(), "撮合厅", now.plus(5, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS), now.plus(4, ChronoUnit.DAYS), maxBuyLimit);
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
            s.setPrice(new BigDecimal("150.00"));
            seats.add(s);
        }
        seatInitializationService.initialize(session.getId(), seats);
        sessionPublicationService.publish(session.getId());
        return session;
    }

    private AppUser registerUser() {
        AppUser user = registrationService.register("wlm_" + UUID.randomUUID().toString().substring(0, 8), "password123");
        createdUserIds.add(user.getId());
        return user;
    }

    @Test
    void concurrentMatchOnSameWaitlistShouldFulfillAtMostOnce() throws Exception {
        TicketSession session = createPublishedSession(2, 4);
        AppUser user = registerUser();
        Long wlId = waitlistService.apply(user.getId(), session.getId(), "A", 2, UUID.randomUUID().toString())
                .waitlist().getId();

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger fulfilledCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    if (waitlistMatchingService.tryMatchSingleWaitlist(wlId)) {
                        fulfilledCount.incrementAndGet();
                    }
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

        assertEquals(1, fulfilledCount.get(), "同一候补并发撮合最多只能兑现一次");
        TicketWaitlist updated = ticketWaitlistMapper.findById(wlId);
        assertEquals("FULFILLED", updated.getStatus());
        assertNotNull(updated.getFulfilledOrderId());
        TicketOrder order = ticketOrderService.findById(updated.getFulfilledOrderId());
        assertEquals("PENDING_PAYMENT", order.getStatus());
        assertEquals("wait:" + wlId, order.getIdempotencyKey());
        assertEquals(2, order.getSeatCount());
    }

    @Test
    void shouldDistinguishPermanentLimitFromTemporaryHeldLimitAndStopSale() {
        TicketSession session = createPublishedSession(3, 1);
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(session.getId());

        // 1. 暂时额度不足（仅 held_count 占满）-> 保持 WAITING；取消原单后下一轮成功兑现
        AppUser userTemp = registerUser();
        OrderPlacementResult pending = orderPlacementService.placeManualOrder(
                userTemp.getId(), session.getId().toString(),
                List.of(seats.get(0).getId().toString()), UUID.randomUUID().toString());
        Long wlTempId = waitlistService.apply(userTemp.getId(), session.getId(), "A", 1, UUID.randomUUID().toString())
                .waitlist().getId();

        assertFalse(waitlistMatchingService.tryMatchSingleWaitlist(wlTempId));
        assertEquals("WAITING", ticketWaitlistMapper.findById(wlTempId).getStatus());

        orderCancellationService.cancel(pending.order().getId(), userTemp.getId());
        assertTrue(waitlistMatchingService.tryMatchSingleWaitlist(wlTempId));
        assertEquals("FULFILLED", ticketWaitlistMapper.findById(wlTempId).getStatus());

        // 2. 永久额度不足（paid_count 占满）-> 转 LIMIT_REJECTED
        AppUser userPaid = registerUser();
        OrderPlacementResult toPay = orderPlacementService.placeManualOrder(
                userPaid.getId(), session.getId().toString(),
                List.of(seats.get(1).getId().toString()), UUID.randomUUID().toString());
        orderPaymentService.pay(toPay.order().getId(), userPaid.getId());
        Long wlPaidId = waitlistService.apply(userPaid.getId(), session.getId(), "A", 1, UUID.randomUUID().toString())
                .waitlist().getId();

        assertFalse(waitlistMatchingService.tryMatchSingleWaitlist(wlPaidId));
        TicketWaitlist rejected = ticketWaitlistMapper.findById(wlPaidId);
        assertEquals("LIMIT_REJECTED", rejected.getStatus());
        assertEquals("QUOTA_LIMIT_EXCEEDED", rejected.getTerminalReason());

        // 3. 停售后不再兑现 -> 转 EXPIRED (SALE_STOPPED)
        AppUser userStopped = registerUser();
        Long wlStopId = waitlistService.apply(userStopped.getId(), session.getId(), "A", 1, UUID.randomUUID().toString())
                .waitlist().getId();
        sessionStopSaleService.stopSale(session.getId());

        assertFalse(waitlistMatchingService.tryMatchSingleWaitlist(wlStopId));
        TicketWaitlist expired = ticketWaitlistMapper.findById(wlStopId);
        assertEquals("EXPIRED", expired.getStatus());
        assertEquals("SALE_STOPPED", expired.getTerminalReason());
    }
}
