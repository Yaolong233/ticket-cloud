package com.example.ticketcloud.web;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.web.dto.CreateTicketSessionRequest;
import com.example.ticketcloud.web.dto.CreateTicketShowRequest;
import com.example.ticketcloud.web.dto.TicketSessionResponse;
import com.example.ticketcloud.web.dto.TicketShowResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** 处理演出信息以及演出下的场次请求。 */
@RestController
public class TicketShowController {
    private final TicketShowService ticketShowService;
    private final TicketSessionService ticketSessionService;

    /** 注入TicketShowController执行业务所需的依赖。 */
    TicketShowController(TicketShowService ticketShowService, TicketSessionService ticketSessionService) {
        this.ticketShowService = ticketShowService;
        this.ticketSessionService = ticketSessionService;
    }

    private void requirePositiveId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("ID 必须为正整数");
        }
    }

    /** 根据编号查询演出项目。 */
    @GetMapping("/api/dev/shows/{id}")
    public ResponseEntity<TicketShowResponse> findById(@PathVariable("id") Long id) {
        requirePositiveId(id);
        TicketShow show = ticketShowService.findById(id);
        if (show == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        TicketShowResponse response = new TicketShowResponse();
        response.setId(show.getId().toString());
        response.setTitle(show.getTitle());
        response.setPosterUrl(show.getPosterUrl());
        response.setDescription(show.getDescription());
        return ResponseEntity.ok(response);
    }

    /** 查询演出下的全部场次。 */
    @GetMapping("/api/dev/shows/{id}/sessions")
    public ResponseEntity<List<TicketSessionResponse>> findByShowId(@PathVariable("id") Long id) {
        requirePositiveId(id);
        List<TicketSession> ticketSessions = ticketSessionService.findByShowId(id);
        if (ticketSessions == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        List<TicketSessionResponse> ticketSessionsResponses = new ArrayList<>();
        for (TicketSession ticketSession : ticketSessions) {
            TicketSessionResponse ticketSessionResponse = new TicketSessionResponse();
            ticketSessionResponse.setId(ticketSession.getId().toString());
            ticketSessionResponse.setShowId(ticketSession.getShowId().toString());
            ticketSessionResponse.setStatus(ticketSession.getStatus());
            ticketSessionResponse.setMaxBuyLimit(ticketSession.getMaxBuyLimit());
            ticketSessionResponse.setVenueName(ticketSession.getVenueName());
            ticketSessionResponse.setSaleEndTime(ticketSession.getSaleEndTime().toInstant(ZoneOffset.UTC));
            ticketSessionResponse.setSaleStartTime(ticketSession.getSaleStartTime().toInstant(ZoneOffset.UTC));
            ticketSessionResponse.setStartTime(ticketSession.getStartTime().toInstant(ZoneOffset.UTC));
            ticketSessionsResponses.add(ticketSessionResponse);
        }
        return ResponseEntity.ok(ticketSessionsResponses);
    }

    /** 根据请求创建演出并返回演出信息。 */
    @PostMapping("/api/dev/shows")
    public ResponseEntity<TicketShowResponse> createShow(@Valid @RequestBody CreateTicketShowRequest request) {
        TicketShow show = ticketShowService.create(
                request.getTitle(),
                request.getDescription(),
                request.getPosterUrl()
        );
        TicketShowResponse response = new TicketShowResponse();
        response.setId(show.getId().toString());
        response.setTitle(request.getTitle());
        response.setDescription(request.getDescription());
        response.setPosterUrl(request.getPosterUrl());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** 在指定演出下创建场次并返回场次信息。 */
    @PostMapping("/api/dev/shows/{id}/sessions")
    public ResponseEntity<TicketSessionResponse> createSession(
            @PathVariable("id") Long showId,
            @Valid @RequestBody CreateTicketSessionRequest request) {
        requirePositiveId(showId);
        TicketSession session = ticketSessionService.create(
                showId,
                request.getVenueName(),
                request.getStartTime(),
                request.getSaleStartTime(),
                request.getSaleEndTime(),
                request.getMaxBuyLimit()
        );

        if (session == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }

        TicketSessionResponse response = new TicketSessionResponse();
        response.setId(session.getId().toString());
        response.setShowId(session.getShowId().toString());
        response.setVenueName(session.getVenueName());
        response.setStartTime(session.getStartTime().toInstant(ZoneOffset.UTC));
        response.setSaleStartTime(session.getSaleStartTime().toInstant(ZoneOffset.UTC));
        response.setSaleEndTime(session.getSaleEndTime().toInstant(ZoneOffset.UTC));
        response.setStatus(session.getStatus());
        response.setMaxBuyLimit(session.getMaxBuyLimit());

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** 查询演出下已发布或已停售的场次。 */
    @GetMapping("/api/v1/shows/{id}/sessions")
    public ResponseEntity<List<TicketSessionResponse>> findPublicByShowId(@PathVariable("id") Long showId) {
        requirePositiveId(showId);
        List<TicketSession> sessions = ticketSessionService.findPublicByShowId(showId);

        if (sessions == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }

        List<TicketSessionResponse> responses = new ArrayList<>();
        for (TicketSession session : sessions) {
            TicketSessionResponse response = new TicketSessionResponse();
            response.setId(session.getId().toString());
            response.setShowId(session.getShowId().toString());
            response.setVenueName(session.getVenueName());
            response.setStartTime(session.getStartTime().toInstant(ZoneOffset.UTC));
            response.setSaleStartTime(session.getSaleStartTime().toInstant(ZoneOffset.UTC));
            response.setSaleEndTime(session.getSaleEndTime().toInstant(ZoneOffset.UTC));
            response.setStatus(session.getStatus());
            response.setMaxBuyLimit(session.getMaxBuyLimit());
            responses.add(response);
        }

        return ResponseEntity.ok(responses);
    }

    /** 返回公开演出详情。 */
    @GetMapping("/api/v1/shows/{id}")
    public ResponseEntity<TicketShowResponse> findPublicById(@PathVariable("id") Long id) {
        requirePositiveId(id);
        TicketShow show = ticketShowService.findById(id);
        if (show == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        TicketShowResponse response = new TicketShowResponse();
        response.setId(show.getId().toString());
        response.setTitle(show.getTitle());
        response.setDescription(show.getDescription());
        response.setPosterUrl(show.getPosterUrl());
        return ResponseEntity.ok(response);
    }
}
