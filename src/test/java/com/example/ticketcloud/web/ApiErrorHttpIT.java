package com.example.ticketcloud.web;

import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import jakarta.servlet.http.Cookie;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证 REST 接口与 Spring Security 统一错误信封（400/401/403/404/409）。 */
@SpringBootTest
@AutoConfigureMockMvc
class ApiErrorHttpIT {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long userId : createdUserIds) {
            jdbcTemplate.update("DELETE FROM app_user WHERE id = ?", userId);
        }
        createdUserIds.clear();
    }

    private String fetchCsrfToken(MockHttpSession session) throws Exception {
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk())
                .andReturn();
        String body = csrfResult.getResponse().getContentAsString();
        Matcher matcher = TOKEN_PATTERN.matcher(body);
        if (!matcher.find()) {
            throw new IllegalStateException("未能从响应解析 CSRF token: " + body);
        }
        return matcher.group(1);
    }

    @Test
    void unauthenticatedAccessShouldReturn401AuthRequiredEnvelope() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"))
                .andExpect(jsonPath("$.error.message").isNotEmpty())
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void badCredentialsOnLoginShouldReturn401BadCredentialsEnvelope() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String token = fetchCsrfToken(session);

        mockMvc.perform(post("/api/v1/auth/login")
                        .session(session)
                        .header("X-CSRF-TOKEN", token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", "non_existent_user")
                        .param("password", "wrong_pass"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("BAD_CREDENTIALS"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void missingCsrfOnWriteRequestShouldReturn403CsrfInvalidEnvelope() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"test_user\",\"password\":\"password123\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CSRF_INVALID"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void nonAdminAccessToAdminRouteShouldReturn403AdminRequiredEnvelope() throws Exception {
        String username = "err_u_" + UUID.randomUUID().toString().substring(0, 8);
        AppUser user = registrationService.register(username, "password123");
        createdUserIds.add(user.getId());

        MockHttpSession session = new MockHttpSession();
        String loginCsrf = fetchCsrfToken(session);

        mockMvc.perform(post("/api/v1/auth/login")
                        .session(session)
                        .header("X-CSRF-TOKEN", loginCsrf)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", username)
                        .param("password", "password123"))
                .andExpect(status().isOk());

        String postLoginCsrf = fetchCsrfToken(session);

        mockMvc.perform(post("/api/v1/admin/sessions/1/publish")
                        .session(session)
                        .header("X-CSRF-TOKEN", postLoginCsrf))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ADMIN_REQUIRED"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void invalidRegisterArgumentsShouldReturn400InvalidArgumentEnvelope() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String token = fetchCsrfToken(session);

        mockMvc.perform(post("/api/v1/auth/register")
                        .session(session)
                        .header("X-CSRF-TOKEN", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"a\",\"password\":\"123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void nonExistentShowShouldReturn404ShowNotFoundEnvelope() throws Exception {
        mockMvc.perform(get("/api/v1/shows/999999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("SHOW_NOT_FOUND"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }
}
