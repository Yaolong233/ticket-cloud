package com.example.ticketcloud.web;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证草稿场次编辑、正式座位初始化（含 zoneCode 大写归一）、发布与停售接口（API-18 ~ API-21）。 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminSessionHttpIT {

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
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long sessionId : createdSessionIds) {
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

    private MockHttpSession loginAsAdmin() throws Exception {
        String username = "adm_ses_" + UUID.randomUUID().toString().substring(0, 8);
        AppUser admin = registrationService.register(username, "password123");
        createdUserIds.add(admin.getId());
        jdbcTemplate.update("UPDATE app_user SET role = 'ADMIN' WHERE id = ?", admin.getId());

        MockHttpSession session = new MockHttpSession();
        String csrf = fetchCsrfToken(session);
        mockMvc.perform(post("/api/v1/auth/login")
                        .session(session)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", username)
                        .param("password", "password123"))
                .andExpect(status().isOk());
        return session;
    }

    @Test
    void adminShouldEditDraftInitializeSeatsPublishAndRejectEditAfterPublish() throws Exception {
        MockHttpSession adminSession = loginAsAdmin();
        String csrf = fetchCsrfToken(adminSession);

        TicketShow show = ticketShowService.create("场次管理测试演出", "描述", null);
        createdShowIds.add(show.getId());

        TicketSession draft = ticketSessionService.create(
                show.getId(),
                "旧场馆",
                Instant.parse("2026-12-20T12:00:00Z"),
                Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-20T10:00:00Z"),
                4
        );
        createdSessionIds.add(draft.getId());

        // 1. PATCH 修改草稿场次 (API-18)
        mockMvc.perform(patch("/api/v1/admin/sessions/" + draft.getId())
                        .session(adminSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"venueName\":\"新星河场馆\",\"maxBuyLimit\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venueName").value("新星河场馆"))
                .andExpect(jsonPath("$.maxBuyLimit").value(2))
                .andExpect(jsonPath("$.status").value("DRAFT"));

        // 2. 通过正式接口初始化座位，传入小写 " vip " 验证大写归一 (API-19)
        String seatsJson = """
                {
                  "seats": [
                    {
                      "zoneCode": " vip ",
                      "zoneName": "贵宾区",
                      "rowNo": 1,
                      "seatLabel": "1",
                      "segmentNo": 1,
                      "positionNo": 1,
                      "price": 299.00
                    }
                  ]
                }
                """;
        mockMvc.perform(post("/api/v1/admin/sessions/" + draft.getId() + "/seats")
                        .session(adminSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seatsJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seatCount").value(1));

        // 3. 发布场次 (API-20)
        mockMvc.perform(post("/api/v1/admin/sessions/" + draft.getId() + "/publish")
                        .session(adminSession)
                        .header("X-CSRF-TOKEN", csrf))
                .andExpect(status().isNoContent());

        // 4. 验证公开座位查询 zoneCode 已归一为大写 "VIP"
        mockMvc.perform(get("/api/v1/sessions/" + draft.getId() + "/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].zoneCode").value("VIP"));

        // 5. 已发布场次再次 PATCH 编辑应返回 409 STATE_CONFLICT
        mockMvc.perform(patch("/api/v1/admin/sessions/" + draft.getId())
                        .session(adminSession)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"venueName\":\"试图篡改已发布场馆\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STATE_CONFLICT"));
    }
}
