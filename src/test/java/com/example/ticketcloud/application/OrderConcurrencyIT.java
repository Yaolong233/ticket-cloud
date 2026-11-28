package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** 验证多线程并发抢购同一座位防超卖，以及同一订单并发支付与取消的终态唯一性。 */
@SpringBootTest
class OrderConcurrencyIT {

    @Autowired
    private OrderPlacementService orderPlacementService;
    @Autowired
    private OrderPaymentService orderPaymentService;
    @Autowired
    private OrderCancellationService orderCancellationService;
    @Autowired
    private TicketOrderService ticketOrderService;
    @Autowired
    private RegistrationService registrationService;
    @Autowired
    private TicketShowService ticketShowService;
    @Autowired
    private TicketSessionService ticketSessionService;
    @Autowired
    private TicketSessionSeatService ticketSessionSeatService;
    @Autowired
    private DatabaseTimeService databaseTimeService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUpTestData() {
        for (Long sessionId : createdSessionIds) {
            jdbcTemplate.update(
                    "DELETE FROM ticket_order_item WHERE order_id IN (SELECT id FROM ticket_order WHERE session_id = ?)",
                    sessionId
            );
            jdbcTemplate.update("DELETE FROM ticket_session_seat WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM ticket_order WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM ticket_user_quota WHERE session_id = ?", sessionId);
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

    @Test
    void concurrentOrdersForSameSeatShouldAllowOnlyOneSuccessWithoutOverselling() throws InterruptedException {
        int threadCount = 10;
        List<AppUser> users = new ArrayList<>();
        for (int i = 0; i < threadCount; i++) {
            String username = "conc_u_" + i + "_" + UUID.randomUUID().toString().substring(0, 6);
            AppUser u = registrationService.register(username, "password123");
            users.add(u);
            createdUserIds.add(u.getId());
        }

        TicketShow show = ticketShowService.create("并发抢座音乐会", "防超卖测试", null);
        createdShowIds.add(show.getId());

        Instant now = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        TicketSession session = ticketSessionService.create(
                show.getId(),
                "万人体育馆",
                now.plus(2, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS),
                4
        );
        createdSessionIds.add(session.getId());

        TicketSessionSeat seat = new TicketSessionSeat();
        seat.setZoneCode("VIP");
        seat.setZoneName("内场VIP");
        seat.setRowNo(1);
        seat.setSeatLabel("1");
        seat.setSegmentNo(1);
        seat.setPositionNo(1);
        seat.setPrice(new BigDecimal("580.00"));
        ticketSessionSeatService.initialize(session.getId(), List.of(seat));
        ticketSessionService.publishDraft(session.getId());

        Long targetSeatId = ticketSessionSeatService.findBySessionId(session.getId()).get(0).getId();

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threadCount);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);
        AtomicReference<Throwable> unexpectedError = new AtomicReference<>();
        AtomicReference<Long> winningOrderId = new AtomicReference<>();

        for (int i = 0; i < threadCount; i++) {
            final AppUser buyer = users.get(i);
            pool.submit(() -> {
                try {
                    startGate.await();
                    OrderPlacementResult res = orderPlacementService.placeManualOrder(
                            buyer.getId(),
                            session.getId().toString(),
                            List.of(targetSeatId.toString()),
                            UUID.randomUUID().toString()
                    );
                    if (res != null && res.created()) {
                        successCount.incrementAndGet();
                        winningOrderId.set(res.order().getId());
                    }
                } catch (BusinessConflictException e) {
                    conflictCount.incrementAndGet();
                } catch (Throwable t) {
                    unexpectedError.compareAndSet(null, t);
                } finally {
                    doneGate.countDown();
                }
            });
        }

        startGate.countDown();
        assertTrue(doneGate.await(15, TimeUnit.SECONDS), "并发抢座超时未完成");
        pool.shutdown();

        assertNull(unexpectedError.get(), () -> "并发抢座出现非预期异常: " + unexpectedError.get());
        assertEquals(1, successCount.get(), "同一个座位只能有 1 笔订单抢购成功");
        assertEquals(threadCount - 1, conflictCount.get(), "其余请求应全部收到业务冲突异常");

        TicketSessionSeat finalSeat = ticketSessionSeatService.findBySessionId(session.getId()).get(0);
        assertEquals("HELD", finalSeat.getStatus());
        assertNotNull(winningOrderId.get());
    }

    @Test
    void concurrentPayAndCancelOnSameOrderShouldReachSingleConsistentTerminalState() throws InterruptedException {
        String username = "race_u_" + UUID.randomUUID().toString().substring(0, 8);
        AppUser user = registrationService.register(username, "password123");
        createdUserIds.add(user.getId());

        TicketShow show = ticketShowService.create("支付取消竞争演出", "终态唯一性测试", null);
        createdShowIds.add(show.getId());

        Instant now = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        TicketSession session = ticketSessionService.create(
                show.getId(),
                "测试剧场",
                now.plus(2, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS),
                4
        );
        createdSessionIds.add(session.getId());

        TicketSessionSeat seat = new TicketSessionSeat();
        seat.setZoneCode("A");
        seat.setZoneName("一层A区");
        seat.setRowNo(1);
        seat.setSeatLabel("1");
        seat.setSegmentNo(1);
        seat.setPositionNo(1);
        seat.setPrice(new BigDecimal("199.00"));
        ticketSessionSeatService.initialize(session.getId(), List.of(seat));
        ticketSessionService.publishDraft(session.getId());

        Long seatId = ticketSessionSeatService.findBySessionId(session.getId()).get(0).getId();
        OrderPlacementResult placed = orderPlacementService.placeManualOrder(
                user.getId(),
                session.getId().toString(),
                List.of(seatId.toString()),
                UUID.randomUUID().toString()
        );
        Long orderId = placed.order().getId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(2);
        AtomicReference<Throwable> unexpectedError = new AtomicReference<>();

        // 线程 1：尝试支付
        pool.submit(() -> {
            try {
                startGate.await();
                orderPaymentService.pay(orderId, user.getId());
            } catch (BusinessConflictException ignored) {
                // 若取消先完成，支付收到业务冲突属于正常预期
            } catch (Throwable t) {
                unexpectedError.compareAndSet(null, t);
            } finally {
                doneGate.countDown();
            }
        });

        // 线程 2：尝试取消
        pool.submit(() -> {
            try {
                startGate.await();
                orderCancellationService.cancel(orderId, user.getId());
            } catch (BusinessConflictException ignored) {
                // 若支付先完成，取消收到业务冲突属于正常预期
            } catch (Throwable t) {
                unexpectedError.compareAndSet(null, t);
            } finally {
                doneGate.countDown();
            }
        });

        startGate.countDown();
        assertTrue(doneGate.await(10, TimeUnit.SECONDS));
        pool.shutdown();

        assertNull(unexpectedError.get(), () -> "并发支付与取消出现非预期异常: " + unexpectedError.get());

        TicketOrder finalOrder = ticketOrderService.findById(orderId);
        TicketSessionSeat finalSeat = ticketSessionSeatService.findBySessionId(session.getId()).get(0);
        Integer heldCount = jdbcTemplate.queryForObject(
                "SELECT held_count FROM ticket_user_quota WHERE user_id = ? AND session_id = ?",
                Integer.class, user.getId(), session.getId()
        );
        Integer paidCount = jdbcTemplate.queryForObject(
                "SELECT paid_count FROM ticket_user_quota WHERE user_id = ? AND session_id = ?",
                Integer.class, user.getId(), session.getId()
        );

        assertEquals(0, heldCount, "无论支付还是取消获胜，最终待支付占用额度都必须为 0");
        if ("PAID".equals(finalOrder.getStatus())) {
            assertEquals("SOLD", finalSeat.getStatus(), "订单已支付时，座位必须为 SOLD");
            assertEquals(1, paidCount, "订单已支付时，已支付额度必须为 1");
            assertNotNull(finalOrder.getPaidAt());
            assertNull(finalOrder.getClosedAt());
        } else if ("CANCELLED".equals(finalOrder.getStatus())) {
            assertEquals("AVAILABLE", finalSeat.getStatus(), "订单已取消时，座位必须释放回 AVAILABLE");
            assertEquals(0, paidCount, "订单已取消时，已支付额度必须为 0");
            assertNotNull(finalOrder.getClosedAt());
            assertNull(finalOrder.getPaidAt());
        } else {
            fail("非预期的订单终态: " + finalOrder.getStatus());
        }
    }
}
