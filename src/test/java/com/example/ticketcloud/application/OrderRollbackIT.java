package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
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

import static org.junit.jupiter.api.Assertions.*;

/** 验证支付或关单过程中发生数据不变量异常时，订单、座位、用户额度三张表能够原子回滚。 */
@SpringBootTest
class OrderRollbackIT {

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
    void payShouldRollbackOrderAndSeatWhenSeatCountMismatches() {
        // 1. 准备测试用户、演出、场次与 2 个座位
        String username = "rb_pay_" + UUID.randomUUID().toString().substring(0, 8);
        AppUser user = registrationService.register(username, "password123");
        createdUserIds.add(user.getId());

        TicketShow show = ticketShowService.create("回滚测试音乐会", "测试描述", null);
        createdShowIds.add(show.getId());

        Instant now = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        TicketSession session = ticketSessionService.create(
                show.getId(),
                "测试场馆",
                now.plus(2, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS),
                4
        );
        createdSessionIds.add(session.getId());

        TicketSessionSeat s1 = buildSeat("A", "前区", 1, "1", 1, 1, new BigDecimal("100.00"));
        TicketSessionSeat s2 = buildSeat("A", "前区", 1, "2", 1, 2, new BigDecimal("100.00"));
        ticketSessionSeatService.initialize(session.getId(), List.of(s1, s2));
        ticketSessionService.publishDraft(session.getId());

        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(session.getId());
        Long seat1Id = seats.get(0).getId();
        Long seat2Id = seats.get(1).getId();

        // 2. 正常下单购买这 2 个座位
        OrderPlacementResult placed = orderPlacementService.placeManualOrder(
                user.getId(),
                session.getId().toString(),
                List.of(seat1Id.toString(), seat2Id.toString()),
                UUID.randomUUID().toString()
        );
        Long orderId = placed.order().getId();

        // 3. 人为制造异常：将第 2 个座位篡改回 AVAILABLE，导致订单记录的 2 座与实际 HELD 的 1 座不一致
        jdbcTemplate.update(
                "UPDATE ticket_session_seat SET status = 'AVAILABLE', current_order_id = NULL, hold_until = NULL WHERE id = ?",
                seat2Id
        );

        // 4. 执行支付，断言抛出 IllegalStateException 并触发整体事务回滚
        assertThrows(IllegalStateException.class, () -> orderPaymentService.pay(orderId, user.getId()));

        // 5. 核对三张表：订单必须回滚回 PENDING_PAYMENT，第 1 个座位必须回滚回 HELD，额度保持 held=2, paid=0
        TicketOrder orderAfterFail = ticketOrderService.findById(orderId);
        assertEquals("PENDING_PAYMENT", orderAfterFail.getStatus());
        assertNull(orderAfterFail.getPaidAt());

        List<TicketSessionSeat> seatsAfterFail = ticketSessionSeatService.findBySessionId(session.getId());
        assertEquals("HELD", seatsAfterFail.get(0).getStatus());

        Integer heldCount = jdbcTemplate.queryForObject(
                "SELECT held_count FROM ticket_user_quota WHERE user_id = ? AND session_id = ?",
                Integer.class, user.getId(), session.getId()
        );
        Integer paidCount = jdbcTemplate.queryForObject(
                "SELECT paid_count FROM ticket_user_quota WHERE user_id = ? AND session_id = ?",
                Integer.class, user.getId(), session.getId()
        );
        assertEquals(2, heldCount);
        assertEquals(0, paidCount);
    }

    @Test
    void cancelShouldRollbackOrderAndSeatWhenQuotaIsInsufficient() {
        // 1. 准备测试用户、演出、场次与 1 个座位
        String username = "rb_can_" + UUID.randomUUID().toString().substring(0, 8);
        AppUser user = registrationService.register(username, "password123");
        createdUserIds.add(user.getId());

        TicketShow show = ticketShowService.create("取消回滚测试", "测试描述", null);
        createdShowIds.add(show.getId());

        Instant now = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        TicketSession session = ticketSessionService.create(
                show.getId(),
                "测试场馆",
                now.plus(2, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS),
                4
        );
        createdSessionIds.add(session.getId());

        TicketSessionSeat s1 = buildSeat("A", "前区", 1, "1", 1, 1, new BigDecimal("88.00"));
        ticketSessionSeatService.initialize(session.getId(), List.of(s1));
        ticketSessionService.publishDraft(session.getId());

        Long seatId = ticketSessionSeatService.findBySessionId(session.getId()).get(0).getId();

        OrderPlacementResult placed = orderPlacementService.placeManualOrder(
                user.getId(),
                session.getId().toString(),
                List.of(seatId.toString()),
                UUID.randomUUID().toString()
        );
        Long orderId = placed.order().getId();

        // 2. 人为将用户额度的 held_count 篡改为 0，使取消订单最后一步归还额度失败
        jdbcTemplate.update(
                "UPDATE ticket_user_quota SET held_count = 0 WHERE user_id = ? AND session_id = ?",
                user.getId(), session.getId()
        );

        // 3. 断言取消操作抛异常，且前面已执行的订单关闭与座位释放均被回滚
        assertThrows(IllegalStateException.class, () -> orderCancellationService.cancel(orderId, user.getId()));

        TicketOrder orderAfterFail = ticketOrderService.findById(orderId);
        assertEquals("PENDING_PAYMENT", orderAfterFail.getStatus());
        assertNull(orderAfterFail.getClosedAt());

        TicketSessionSeat seatAfterFail = ticketSessionSeatService.findBySessionId(session.getId()).get(0);
        assertEquals("HELD", seatAfterFail.getStatus());
    }

    private TicketSessionSeat buildSeat(
            String zoneCode, String zoneName, int rowNo, String label, int segNo, int posNo, BigDecimal price) {
        TicketSessionSeat seat = new TicketSessionSeat();
        seat.setZoneCode(zoneCode);
        seat.setZoneName(zoneName);
        seat.setRowNo(rowNo);
        seat.setSeatLabel(label);
        seat.setSegmentNo(segNo);
        seat.setPositionNo(posNo);
        seat.setPrice(price);
        return seat;
    }
}
