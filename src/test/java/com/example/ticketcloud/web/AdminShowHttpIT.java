package com.example.ticketcloud.web;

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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证正式管理端演出与场次创建及 PATCH 部分更新接口（API-15 ~ API-17）。 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminShowHttpIT {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID_PATTERN = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdSessionIds = new ArrayList<>();
    private final List<Long> createdShowIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long sessionId : createdSessionIds) {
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
        String username = "admin_" + UUID.randomUUID().toString().substring(0, 8);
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
    void adminShouldCreateAndPatchShowAndCreateDraftSession() throws Exception {
        MockHttpSession session = loginAsAdmin();
        String csrf = fetchCsrfToken(session);

        // 1. 创建演出 (API-15)
        MvcResult createShowRes = mockMvc.perform(post("/api/v1/admin/shows")
                        .session(session)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"初始音乐会\",\"description\":\"初始描述\",\"posterUrl\":\"https://example.com/a.png\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("初始音乐会"))
                .andReturn();

        Matcher idMatcher = ID_PATTERN.matcher(createShowRes.getResponse().getContentAsString());
        if (!idMatcher.find()) {
            throw new IllegalStateException("未解析到 showId");
        }
        Long showId = Long.parseLong(idMatcher.group(1));
        createdShowIds.add(showId);

        // 2. PATCH 部分更新演出 (API-16)：只修改 title 并清空 posterUrl，保留 description
        mockMvc.perform(patch("/api/v1/admin/shows/" + showId)
                        .session(session)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"更新后音乐会\",\"posterUrl\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("更新后音乐会"))
                .andExpect(jsonPath("$.description").value("初始描述"))
                .andExpect(jsonPath("$.posterUrl").isEmpty());

        // 3. PATCH 传空 JSON 或空白 title 应返回 400 INVALID_ARGUMENT
        mockMvc.perform(patch("/api/v1/admin/shows/" + showId)
                        .session(session)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"));

        mockMvc.perform(patch("/api/v1/admin/shows/" + showId)
                        .session(session)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"));

        // 4. 在该演出下创建场次 (API-17)
        MvcResult createSessionRes = mockMvc.perform(post("/api/v1/admin/shows/" + showId + "/sessions")
                        .session(session)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"venueName\":\"主大厅\",\"startTime\":\"2026-12-10T12:00:00Z\",\"saleStartTime\":\"2026-12-01T00:00:00Z\",\"saleEndTime\":\"2026-12-10T10:00:00Z\",\"maxBuyLimit\":4}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.venueName").value("主大厅"))
                .andReturn();

        Matcher sessionMatcher = ID_PATTERN.matcher(createSessionRes.getResponse().getContentAsString());
        if (sessionMatcher.find()) {
            createdSessionIds.add(Long.parseLong(sessionMatcher.group(1)));
        }
    }
}
