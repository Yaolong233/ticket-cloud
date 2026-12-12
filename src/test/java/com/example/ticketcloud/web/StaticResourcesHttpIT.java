package com.example.ticketcloud.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证用户端与管理端静态资源可匿名加载（TASK-10 / TASK-11）。 */
@SpringBootTest
@AutoConfigureMockMvc
class StaticResourcesHttpIT {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void anonymousShouldLoadUserAndAdminStaticAssets() throws Exception {
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Ticket Cloud")));

        MvcResult adminHtml = mockMvc.perform(get("/admin.html"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(adminHtml.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("管理后台"));

        mockMvc.perform(get("/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Idempotency-Key")))
                .andExpect(content().string(containsString("format=compact")))
                .andExpect(content().string(containsString("autoSelect")));

        mockMvc.perform(get("/admin.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/api/v1/admin/shows")))
                .andExpect(content().string(containsString("/preheat")));

        mockMvc.perform(get("/app.css"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("--seat-available")));
    }
}
