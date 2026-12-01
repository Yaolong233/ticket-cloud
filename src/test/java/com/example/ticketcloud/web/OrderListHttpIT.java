package com.example.ticketcloud.web;

import com.example.ticketcloud.application.OrderPaymentService;
import com.example.ticketcloud.application.OrderPlacementResult;
import com.example.ticketcloud.application.OrderPlacementService;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证本人订单分页（API-12，数据隔离且不含 userId）及管理端动态筛选订单分页（API-22，含 userId）。 */
@SpringBootTest
@AutoConfigureMockMvc
class OrderListHttpIT {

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
    private TicketSessionSeatService ticketSessionSeatService;

    @Autowired
    private OrderPlacementService orderPlacementService;

    @Autowired
    private OrderPaymentService orderPaymentService;

    @Autowired
    private DatabaseTimeService databaseTimeService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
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

    private String fetchCsrfToken(MockHttpSession session) throws Exception {
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk())
                .andReturn();
        Matcher matcher = TOKEN_PATTERN.matcher(csrfResult.getResponse().getContentAsString());
        if (!matcher.find()) {
            throw new IllegalStateException("未能解析 CSRF token");
        }
        return matcher.group(1);
    }

    private MockHttpSession login(String username, String password) throws Exception {
        MockHttpSession session = new MockHttpSession();
        String csrf = fetchCsrfToken(session);
        mockMvc.perform(post("/api/v1/auth/login")
                        .session(session)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().isOk());
        return session;
    }

    private TicketSessionSeat buildSeat(int posNo, String label) {
        TicketSessionSeat seat = new TicketSessionSeat();
        seat.setZoneCode("A");
        seat.setZoneName("A区");
        seat.setRowNo(1);
        seat.setSeatLabel(label);
        seat.setSegmentNo(1);
        seat.setPositionNo(posNo);
        seat.setPrice(new BigDecimal("150.00"));
        return seat;
    }

    @Test
    void userListShouldBeIsolatedAndAdminListShouldSupportOptionalFilters() throws Exception {
        // 1. 注册两个普通用户和一个管理员
        String u1Name = "ord_u1_" + UUID.randomUUID().toString().substring(0, 8);
        String u2Name = "ord_u2_" + UUID.randomUUID().toString().substring(0, 8);
        String adminName = "ord_adm_" + UUID.randomUUID().toString().substring(0, 8);

        AppUser user1 = registrationService.register(u1Name, "password123");
        AppUser user2 = registrationService.register(u2Name, "password123");
        AppUser admin = registrationService.register(adminName, "password123");
        createdUserIds.addAll(List.of(user1.getId(), user2.getId(), admin.getId()));
        jdbcTemplate.update("UPDATE app_user SET role = 'ADMIN' WHERE id = ?", admin.getId());

        // 2. 创建演出、场次和 2 个座位并发布
        TicketShow show = ticketShowService.create("订单列表测试音乐会", "描述", null);
        createdShowIds.add(show.getId());

        Instant now = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        TicketSession ticketSession = ticketSessionService.create(
                show.getId(),
                "订单测试大厅",
                now.plus(2, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS),
                4
        );
        createdSessionIds.add(ticketSession.getId());

        ticketSessionSeatService.initialize(ticketSession.getId(), List.of(buildSeat(1, "1"), buildSeat(2, "2")));
        ticketSessionService.publishDraft(ticketSession.getId());
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(ticketSession.getId());

        // 3. user1 下单并支付（PAID），user2 下单不支付（PENDING_PAYMENT）
        OrderPlacementResult order1Res = orderPlacementService.placeManualOrder(
                user1.getId(), ticketSession.getId().toString(),
                List.of(seats.get(0).getId().toString()), UUID.randomUUID().toString());
        orderPaymentService.pay(order1Res.order().getId(), user1.getId());

        OrderPlacementResult order2Res = orderPlacementService.placeManualOrder(
                user2.getId(), ticketSession.getId().toString(),
                List.of(seats.get(1).getId().toString()), UUID.randomUUID().toString());

        // 4. 验证 user1 查询本人订单列表：只能看到自己的 1 笔，且不含 userId 字段
        MockHttpSession user1Session = login(u1Name, "password123");
        mockMvc.perform(get("/api/v1/orders").session(user1Session).param("page", "1").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(order1Res.order().getId().toString()))
                .andExpect(jsonPath("$.items[0].status").value("PAID"))
                .andExpect(jsonPath("$.items[0].userId").doesNotExist());

        // 5. 普通用户访问管理端订单列表应返回 403 ADMIN_REQUIRED
        mockMvc.perform(get("/api/v1/admin/orders").session(user1Session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ADMIN_REQUIRED"));

        // 6. 管理员按 sessionId 查询（不传 status）：能查到两笔订单且都带 userId
        MockHttpSession adminSession = login(adminName, "password123");
        mockMvc.perform(get("/api/v1/admin/orders")
                        .session(adminSession)
                        .param("sessionId", ticketSession.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].userId").isNotEmpty());

        // 7. 管理员按 sessionId + status=PAID 联合筛选：只返回 user1 的那笔
        mockMvc.perform(get("/api/v1/admin/orders")
                        .session(adminSession)
                        .param("sessionId", ticketSession.getId().toString())
                        .param("status", "PAID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(order1Res.order().getId().toString()))
                .andExpect(jsonPath("$.items[0].userId").value(user1.getId().toString()));

        // 8. 管理员传入非法 status 应返回 400 INVALID_ARGUMENT
        mockMvc.perform(get("/api/v1/admin/orders")
                        .session(adminSession)
                        .param("status", "UNKNOWN_STATUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"));

        // 验证 order2 ID 存在以消除未使用警告
        mockMvc.perform(get("/api/v1/admin/orders")
                        .session(adminSession)
                        .param("sessionId", ticketSession.getId().toString())
                        .param("status", "PENDING_PAYMENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(order2Res.order().getId().toString()));
    }
}
