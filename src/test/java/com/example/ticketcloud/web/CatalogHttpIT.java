package com.example.ticketcloud.web;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证公开演出目录分页列表与可见性规则（API-06, API-07, API-08）。 */
@SpringBootTest
@AutoConfigureMockMvc
class CatalogHttpIT {

    @Autowired
    private MockMvc mockMvc;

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

    @AfterEach
    void cleanUp() {
        for (Long sessionId : createdSessionIds) {
            jdbcTemplate.update("DELETE FROM ticket_session_seat WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM ticket_session WHERE id = ?", sessionId);
        }
        for (Long showId : createdShowIds) {
            jdbcTemplate.update("DELETE FROM ticket_show WHERE id = ?", showId);
        }
        createdSessionIds.clear();
        createdShowIds.clear();
    }

    @Test
    void draftShowShouldBeHiddenAndPublishedShowShouldBeVisibleInListAndDetail() throws Exception {
        // 1. 创建纯草稿演出（包含 1 个 DRAFT 场次）
        TicketShow draftShow = ticketShowService.create("未公开草稿演出", "草稿描述", null);
        createdShowIds.add(draftShow.getId());

        Instant now = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        TicketSession draftSession = ticketSessionService.create(
                draftShow.getId(),
                "草稿场馆",
                now.plus(2, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS),
                4
        );
        createdSessionIds.add(draftSession.getId());

        // 2. 创建已发布公开演出（包含 1 个 PUBLISHED 场次）
        TicketShow publicShow = ticketShowService.create("公开星河音乐会", "公开描述", null);
        createdShowIds.add(publicShow.getId());

        TicketSession publicSession = ticketSessionService.create(
                publicShow.getId(),
                "星河大厅",
                now.plus(3, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(2, ChronoUnit.DAYS),
                4
        );
        createdSessionIds.add(publicSession.getId());

        TicketSessionSeat seat = new TicketSessionSeat();
        seat.setZoneCode("A");
        seat.setZoneName("A区");
        seat.setRowNo(1);
        seat.setSeatLabel("1");
        seat.setSegmentNo(1);
        seat.setPositionNo(1);
        seat.setPrice(new BigDecimal("120.00"));
        ticketSessionSeatService.initialize(publicSession.getId(), List.of(seat));
        ticketSessionService.publishDraft(publicSession.getId());

        // 3. 验证草稿演出详情返回 404 SHOW_NOT_FOUND
        mockMvc.perform(get("/api/v1/shows/" + draftShow.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("SHOW_NOT_FOUND"));

        // 4. 验证公开演出详情返回 200
        mockMvc.perform(get("/api/v1/shows/" + publicShow.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(publicShow.getId().toString()))
                .andExpect(jsonPath("$.title").value("公开星河音乐会"));

        // 5. 验证公开演出列表包含 publicShow 且分页结构完整
        mockMvc.perform(get("/api/v1/shows").param("page", "1").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.items[?(@.id == '" + publicShow.getId() + "')]").exists())
                .andExpect(jsonPath("$.items[?(@.id == '" + draftShow.getId() + "')]").doesNotExist());

        // 6. 验证非法分页参数返回 400 INVALID_ARGUMENT
        mockMvc.perform(get("/api/v1/shows").param("page", "0").param("size", "20"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"));

        mockMvc.perform(get("/api/v1/shows").param("page", "1").param("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ARGUMENT"));
    }
}
