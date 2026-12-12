package com.example.ticketcloud.waitlist;

import com.example.ticketcloud.application.SeatInitializationService;
import com.example.ticketcloud.application.SessionPublicationService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.waitlist.model.TicketWaitlist;
import com.example.ticketcloud.waitlist.service.WaitlistPlacementResult;
import com.example.ticketcloud.waitlist.service.WaitlistService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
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

/** 验证数据库候补申请幂等、同区唯一 WAITING 并发控制与本人取消（TASK-18）。 */
@SpringBootTest
class WaitlistServiceIT {

    @Autowired
    private WaitlistService waitlistService;
    @Autowired
    private TicketShowService ticketShowService;
    @Autowired
    private TicketSessionService ticketSessionService;
    @Autowired
    private SeatInitializationService seatInitializationService;
    @Autowired
    private SessionPublicationService sessionPublicationService;
    @Autowired
    private RegistrationService registrationService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @BeforeEach
    void ensureWaitlistTableExists() throws Exception {
        String sql = Files.readString(Path.of("sql/009_create_ticket_waitlist.sql"));
        for (String stmt : sql.split(";")) {
            String trimmed = stmt.trim();
            if (!trimmed.isEmpty() && !trimmed.toUpperCase().startsWith("USE ")) {
                jdbcTemplate.execute(trimmed);
            }
        }
    }

    @AfterEach
    void cleanUp() {
        for (Long sessionId : createdSessionIds) {
            jdbcTemplate.update("DELETE FROM ticket_waitlist WHERE session_id = ?", sessionId);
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

    private TicketSession createPublishedSession() {
        TicketShow show = ticketShowService.create("候补测试演出", "描述", null);
        createdShowIds.add(show.getId());
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        TicketSession session = ticketSessionService.create(
                show.getId(), "候补厅", now.plus(5, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS), now.plus(4, ChronoUnit.DAYS), 4);
        createdSessionIds.add(session.getId());

        TicketSessionSeat s = new TicketSessionSeat();
        s.setZoneCode("A");
        s.setZoneName("前区");
        s.setRowNo(1);
        s.setSegmentNo(1);
        s.setPositionNo(1);
        s.setSeatLabel("A1-1");
        s.setPrice(new BigDecimal("199.00"));
        seatInitializationService.initialize(session.getId(), List.of(s));
        sessionPublicationService.publish(session.getId());
        return session;
    }

    private AppUser registerUser() {
        AppUser user = registrationService.register("wl_" + UUID.randomUUID().toString().substring(0, 8), "password123");
        createdUserIds.add(user.getId());
        return user;
    }

    @Test
    void applyIdempotencyActiveLimitAndCancelLifecycle() {
        TicketSession session = createPublishedSession();
        AppUser user = registerUser();
        AppUser otherUser = registerUser();
        String key1 = UUID.randomUUID().toString();

        // 1. 首次申请（小写区域自动归一为 "A"）
        WaitlistPlacementResult first = waitlistService.apply(user.getId(), session.getId(), " a ", 2, key1);
        assertTrue(first.created());
        assertEquals("A", first.waitlist().getZoneCode());
        assertEquals("WAITING", first.waitlist().getStatus());
        assertEquals(2, first.waitlist().getNeedCount());

        // 2. 同键同参重试（大写 "A"）-> 幂等返回原记录
        WaitlistPlacementResult retry = waitlistService.apply(user.getId(), session.getId(), "A", 2, key1);
        assertFalse(retry.created());
        assertEquals(first.waitlist().getId(), retry.waitlist().getId());

        // 3. 同键异参 -> 409 IDEMPOTENCY_CONFLICT
        BusinessConflictException conflict = assertThrows(BusinessConflictException.class, () ->
                waitlistService.apply(user.getId(), session.getId(), "A", 1, key1));
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.getErrorCode());

        // 4. 新键同场同区重复申请 -> 409 WAITLIST_ALREADY_ACTIVE
        BusinessConflictException activeEx = assertThrows(BusinessConflictException.class, () ->
                waitlistService.apply(user.getId(), session.getId(), "A", 1, UUID.randomUUID().toString()));
        assertEquals(ErrorCode.WAITLIST_ALREADY_ACTIVE, activeEx.getErrorCode());

        // 5. 他人取消返回 null（404）
        assertNull(waitlistService.cancel(first.waitlist().getId(), otherUser.getId()));

        // 6. 本人取消成功，且重复取消幂等
        TicketWaitlist cancelled = waitlistService.cancel(first.waitlist().getId(), user.getId());
        assertEquals("CANCELLED", cancelled.getStatus());
        assertEquals("USER_CANCELLED", cancelled.getTerminalReason());

        TicketWaitlist cancelAgain = waitlistService.cancel(first.waitlist().getId(), user.getId());
        assertEquals("CANCELLED", cancelAgain.getStatus());

        // 7. 取消后可重新申请
        WaitlistPlacementResult reapplied = waitlistService.apply(
                user.getId(), session.getId(), "A", 1, UUID.randomUUID().toString());
        assertTrue(reapplied.created());
        assertEquals("WAITING", reapplied.waitlist().getStatus());
    }

    @Test
    void concurrentApplyForSameUserAndZoneShouldAllowAtMostOneWaiting() throws Exception {
        TicketSession session = createPublishedSession();
        AppUser user = registerUser();

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger alreadyActive = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    waitlistService.apply(user.getId(), session.getId(), "A", 1, UUID.randomUUID().toString());
                    success.incrementAndGet();
                } catch (BusinessConflictException ex) {
                    assertEquals(ErrorCode.WAITLIST_ALREADY_ACTIVE, ex.getErrorCode());
                    alreadyActive.incrementAndGet();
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
        assertEquals(threads - 1, alreadyActive.get());
    }
}
