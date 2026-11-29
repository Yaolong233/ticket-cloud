package com.example.ticketcloud.web;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.web.dto.*;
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

    /** 将演出领域对象转换为客户端响应 DTO。 */
    private TicketShowResponse toShowResponse(TicketShow show) {
        TicketShowResponse response = new TicketShowResponse();
        response.setId(show.getId().toString());
        response.setTitle(show.getTitle());
        response.setDescription(show.getDescription());
        response.setPosterUrl(show.getPosterUrl());
        return response;
    }

    /** 将场次领域对象转换为客户端响应 DTO。 */
    private TicketSessionResponse toSessionResponse(TicketSession session) {
        TicketSessionResponse response = new TicketSessionResponse();
        response.setId(session.getId().toString());
        response.setShowId(session.getShowId().toString());
        response.setVenueName(session.getVenueName());
        response.setStartTime(session.getStartTime().toInstant(ZoneOffset.UTC));
        response.setSaleStartTime(session.getSaleStartTime().toInstant(ZoneOffset.UTC));
        response.setSaleEndTime(session.getSaleEndTime().toInstant(ZoneOffset.UTC));
        response.setStatus(session.getStatus());
        response.setMaxBuyLimit(session.getMaxBuyLimit());
        return response;
    }

    /** 根据编号查询演出项目。 */
    @GetMapping("/api/dev/shows/{id}")
    public ResponseEntity<TicketShowResponse> findById(@PathVariable("id") Long id) {
        requirePositiveId(id);
        TicketShow show = ticketShowService.findById(id);
        if (show == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        return ResponseEntity.ok(toShowResponse(show));
    }

    /** 查询演出下的全部场次。 */
    @GetMapping("/api/dev/shows/{id}/sessions")
    public ResponseEntity<List<TicketSessionResponse>> findByShowId(@PathVariable("id") Long id) {
        requirePositiveId(id);
        List<TicketSession> ticketSessions = ticketSessionService.findByShowId(id);
        if (ticketSessions == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        List<TicketSessionResponse> responses = new ArrayList<>();
        for (TicketSession ticketSession : ticketSessions) {
            responses.add(toSessionResponse(ticketSession));
        }
        return ResponseEntity.ok(responses);
    }

    /** 根据请求创建演出并返回演出信息。 */
    @PostMapping("/api/dev/shows")
    public ResponseEntity<TicketShowResponse> createShow(@Valid @RequestBody CreateTicketShowRequest request) {
        TicketShow show = ticketShowService.create(
                request.getTitle(),
                request.getDescription(),
                request.getPosterUrl()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(toShowResponse(show));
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

        return ResponseEntity.status(HttpStatus.CREATED).body(toSessionResponse(session));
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
            responses.add(toSessionResponse(session));
        }

        return ResponseEntity.ok(responses);
    }

    /** 返回公开演出详情。 */
    @GetMapping("/api/v1/shows/{id}")
    public ResponseEntity<TicketShowResponse> findPublicById(@PathVariable("id") Long id) {
        requirePositiveId(id);
        TicketShow show = ticketShowService.findPublicById(id);
        if (show == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        return ResponseEntity.ok(toShowResponse(show));
    }

    /** 分页返回至少包含一个已发布或已停售场次的公开演出列表。 */
    @GetMapping("/api/v1/shows")
    public ResponseEntity<PageResponse<TicketShowResponse>> listPublicShows(
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw new IllegalArgumentException("分页参数不合法");
        }
        int offset = (page - 1) * size;

        long total = ticketShowService.countPublicShows();
        List<TicketShow> publicShows = ticketShowService.findPublicShows(offset, size);
        List<TicketShowResponse> responses = new ArrayList<>();
        for (TicketShow show : publicShows) {
            responses.add(toShowResponse(show));
        }
        return ResponseEntity.ok(new PageResponse<>(responses, page, size, total));
    }
}
