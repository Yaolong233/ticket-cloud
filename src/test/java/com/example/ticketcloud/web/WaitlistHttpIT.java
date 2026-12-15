package com.example.ticketcloud.web;

import com.example.ticketcloud.application.SeatInitializationService;
import com.example.ticketcloud.application.SessionPublicationService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证候补申请、分页列表与取消 HTTP 接口（API-24 ~ API-26，TASK-19）。 */
@SpringBootTest
@AutoConfigureMockMvc
class WaitlistHttpIT {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID_PATTERN = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"");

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
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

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
        TicketShow show = ticketShowService.create("候补HTTP测试演出", "描述", null);
        createdShowIds.add(show.getId());
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        TicketSession session = ticketSessionService.create(
                show.getId(), "测试厅", now.plus(5, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS), now.plus(4, ChronoUnit.DAYS), 4);
        createdSessionIds.add(session.getId());

        TicketSessionSeat s = new TicketSessionSeat();
        s.setZoneCode("A");
        s.setZoneName("A区");
        s.setRowNo(1);
        s.setSegmentNo(1);
        s.setPositionNo(1);
        s.setSeatLabel("A1-1");
        s.setPrice(new BigDecimal("180.00"));
        seatInitializationService.initialize(session.getId(), List.of(s));
        sessionPublicationService.publish(session.getId());
        return session;
    }

    private String fetchCsrf(MockHttpSession session) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk())
                .andReturn();
        Matcher m = TOKEN_PATTERN.matcher(res.getResponse().getContentAsString());
        assertTrue(m.find());
        return m.group(1);
    }

    private MockHttpSession loginNewUser() throws Exception {
        String username = "wlhttp_" + UUID.randomUUID().toString().substring(0, 8);
        AppUser user = registrationService.register(username, "password123");
        createdUserIds.add(user.getId());
        MockHttpSession httpSession = new MockHttpSession();
        String csrf = fetchCsrf(httpSession);
        mockMvc.perform(post("/api/v1/auth/login")
                        .session(httpSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", username)
                        .param("password", "password123"))
                .andExpect(status().isOk());
        return httpSession;
    }

    @Test
    void waitlistApisShouldSupportCreateRetryListAndIsolatedCancel() throws Exception {
        TicketSession session = createPublishedSession();
        MockHttpSession userA = loginNewUser();
        MockHttpSession userB = loginNewUser();
        String csrfA = fetchCsrf(userA);
        String csrfB = fetchCsrf(userB);
        String idemKey = UUID.randomUUID().toString();

        // 1. 创建候补 -> 201
        MvcResult created = mockMvc.perform(post("/api/v1/waitlists")
                        .session(userA)
                        .header("X-CSRF-TOKEN", csrfA)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + session.getId() + "\",\"zoneCode\":\"a\",\"needCount\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.zoneCode").value("A"))
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andReturn();

        Matcher idMatcher = ID_PATTERN.matcher(created.getResponse().getContentAsString());
        assertTrue(idMatcher.find());
        String waitlistId = idMatcher.group(1);

        // 2. 同键同参重试 -> 200
        mockMvc.perform(post("/api/v1/waitlists")
                        .session(userA)
                        .header("X-CSRF-TOKEN", csrfA)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + session.getId() + "\",\"zoneCode\":\"A\",\"needCount\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(waitlistId));

        // 3. 列表隔离：userA 可见 1 条，userB 可见 0 条
        mockMvc.perform(get("/api/v1/waitlists").session(userA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(waitlistId));

        mockMvc.perform(get("/api/v1/waitlists").session(userB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        // 4. userB 跨用户取消 -> 404 WAITLIST_NOT_FOUND
        mockMvc.perform(post("/api/v1/waitlists/" + waitlistId + "/cancel")
                        .session(userB)
                        .header("X-CSRF-TOKEN", csrfB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAITLIST_NOT_FOUND"));

        // 5. userA 取消成功且重复取消幂等 -> 200 CANCELLED
        mockMvc.perform(post("/api/v1/waitlists/" + waitlistId + "/cancel")
                        .session(userA)
                        .header("X-CSRF-TOKEN", csrfA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.terminalReason").value("USER_CANCELLED"));

        mockMvc.perform(post("/api/v1/waitlists/" + waitlistId + "/cancel")
                        .session(userA)
                        .header("X-CSRF-TOKEN", csrfA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }
}
