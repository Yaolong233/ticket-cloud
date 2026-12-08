package com.example.ticketcloud.web;

import com.example.ticketcloud.application.SeatInitializationService;
import com.example.ticketcloud.application.SeatQueryService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.web.dto.CreateSessionSeatRequest;
import com.example.ticketcloud.web.dto.CreateTicketSessionRequest;
import com.example.ticketcloud.web.dto.CreateTicketShowRequest;
import com.example.ticketcloud.web.dto.InitializeSessionSeatsRequest;
import com.example.ticketcloud.web.dto.TicketSessionResponse;
import com.example.ticketcloud.web.dto.TicketSessionSeatResponse;
import com.example.ticketcloud.web.dto.TicketShowResponse;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 开发调试路由控制器，仅在 ticket.dev-endpoints.enabled=true 时注册。 */
@RestController
@ConditionalOnProperty(name = "ticket.dev-endpoints.enabled", havingValue = "true", matchIfMissing = true)
public class DevCatalogController {

    private final TicketShowService ticketShowService;
    private final TicketSessionService ticketSessionService;
    private final SeatInitializationService seatInitializationService;
    private final SeatQueryService seatQueryService;

    public DevCatalogController(
            TicketShowService ticketShowService,
            TicketSessionService ticketSessionService,
            SeatInitializationService seatInitializationService,
            SeatQueryService seatQueryService) {
        this.ticketShowService = ticketShowService;
        this.ticketSessionService = ticketSessionService;
        this.seatInitializationService = seatInitializationService;
        this.seatQueryService = seatQueryService;
    }

    private void requirePositiveId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("ID 必须为正整数");
        }
    }

    private TicketShowResponse toShowResponse(TicketShow show) {
        TicketShowResponse response = new TicketShowResponse();
        response.setId(show.getId().toString());
        response.setTitle(show.getTitle());
        response.setDescription(show.getDescription());
        response.setPosterUrl(show.getPosterUrl());
        return response;
    }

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

    private List<TicketSessionSeatResponse> toSeatResponses(List<TicketSessionSeat> seats) {
        List<TicketSessionSeatResponse> responses = new ArrayList<>();
        for (TicketSessionSeat seat : seats) {
            TicketSessionSeatResponse response = new TicketSessionSeatResponse();
            response.setId(seat.getId().toString());
            response.setSessionId(seat.getSessionId().toString());
            response.setZoneCode(seat.getZoneCode());
            response.setZoneName(seat.getZoneName());
            response.setRowNo(seat.getRowNo());
            response.setSeatLabel(seat.getSeatLabel());
            response.setSegmentNo(seat.getSegmentNo());
            response.setPositionNo(seat.getPositionNo());
            response.setSeatOffset(seat.getSeatOffset());
            response.setPrice(seat.getPrice().toPlainString());
            response.setStatus(seat.getStatus());
            responses.add(response);
        }
        return responses;
    }

    /** 根据编号查询演出项目（调试入口）。 */
    @GetMapping("/api/dev/shows/{id}")
    public ResponseEntity<TicketShowResponse> findById(@PathVariable("id") Long id) {
        requirePositiveId(id);
        TicketShow show = ticketShowService.findById(id);
        if (show == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        return ResponseEntity.ok(toShowResponse(show));
    }

    /** 查询演出下的全部场次（调试入口）。 */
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

    /** 根据请求创建演出（调试入口）。 */
    @PostMapping("/api/dev/shows")
    public ResponseEntity<TicketShowResponse> createShow(@Valid @RequestBody CreateTicketShowRequest request) {
        TicketShow show = ticketShowService.create(
                request.getTitle(),
                request.getDescription(),
                request.getPosterUrl()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(toShowResponse(show));
    }

    /** 在指定演出下创建场次（调试入口）。 */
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

    /** 初始化指定场次座位（调试入口）。 */
    @PostMapping("/api/dev/sessions/{id}/seats")
    public ResponseEntity<Map<String, Integer>> initializeSeats(
            @PathVariable("id") Long sessionId,
            @Valid @RequestBody InitializeSessionSeatsRequest request) {
        requirePositiveId(sessionId);
        List<TicketSessionSeat> seats = new ArrayList<>();
        for (CreateSessionSeatRequest seatRequest : request.getSeats()) {
            TicketSessionSeat seat = new TicketSessionSeat();
            seat.setZoneCode(seatRequest.getZoneCode());
            seat.setZoneName(seatRequest.getZoneName());
            seat.setRowNo(seatRequest.getRowNo());
            seat.setSeatLabel(seatRequest.getSeatLabel());
            seat.setSegmentNo(seatRequest.getSegmentNo());
            seat.setPositionNo(seatRequest.getPositionNo());
            seat.setPrice(seatRequest.getPrice());
            seats.add(seat);
        }
        Integer seatCount = seatInitializationService.initialize(sessionId, seats);
        if (seatCount == null) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("seatCount", seatCount));
    }

    /** 返回管理员查看的场次座位列表（调试入口）。 */
    @GetMapping("/api/dev/sessions/{id}/seats")
    public ResponseEntity<List<TicketSessionSeatResponse>> findSeatsBySessionId(
            @PathVariable("id") Long sessionId) {
        requirePositiveId(sessionId);
        List<TicketSessionSeat> seats = seatQueryService.findBySessionId(sessionId);
        if (seats == null) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        return ResponseEntity.ok(toSeatResponses(seats));
    }
}
