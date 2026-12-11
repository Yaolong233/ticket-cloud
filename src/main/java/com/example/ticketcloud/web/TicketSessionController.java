package com.example.ticketcloud.web;

import com.example.ticketcloud.application.SeatInitializationService;
import com.example.ticketcloud.application.SeatMapService;
import com.example.ticketcloud.application.SeatQueryService;
import com.example.ticketcloud.application.SessionPublicationService;
import com.example.ticketcloud.application.SessionStopSaleService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.common.resilience.SentinelGuard;
import com.example.ticketcloud.common.resilience.SentinelRuleConfig;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.web.dto.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 处理场次发布、停售、座位初始化及查询请求。 */
@RestController
public class TicketSessionController {
    private final SeatInitializationService seatInitializationService;
    private final SeatQueryService seatQueryService;
    private final SeatMapService seatMapService;
    private final SessionPublicationService sessionPublicationService;
    private final SessionStopSaleService sessionStopSaleService;
    private final TicketSessionService ticketSessionService;
    private final SentinelGuard sentinelGuard;
    /** 注入TicketSessionController执行业务所需的依赖。 */
    TicketSessionController(
            SeatInitializationService seatInitializationService,
            SeatQueryService seatQueryService,
            SeatMapService seatMapService,
            SessionPublicationService sessionPublicationService,
            SessionStopSaleService sessionStopSaleService,
            TicketSessionService ticketSessionService,
            SentinelGuard sentinelGuard
        ) {
        this.seatInitializationService = seatInitializationService;
        this.seatQueryService = seatQueryService;
        this.seatMapService = seatMapService;
        this.sessionPublicationService = sessionPublicationService;
        this.sessionStopSaleService = sessionStopSaleService;
        this.ticketSessionService = ticketSessionService;
        this.sentinelGuard = sentinelGuard;
    }

    private void requirePositiveId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("ID 必须为正整数");
        }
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

    /** 将座位列表转换为客户端使用的响应列表。 */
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

    /** 接收座位列表并初始化指定场次的布局。 */
    @PostMapping("/api/v1/admin/sessions/{id}/seats")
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

    /** 检查发布条件并发布场次。 */
    @PostMapping("/api/v1/admin/sessions/{id}/publish")
    public ResponseEntity<Void> publish(@PathVariable("id") Long sessionId) {
        requirePositiveId(sessionId);
        boolean result = sessionPublicationService.publish(sessionId);
        if (!result) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        return ResponseEntity.noContent().build();
    }

    /** 将已发布场次改为停售。 */
    @PostMapping("/api/v1/admin/sessions/{id}/stop-sale")
    public ResponseEntity<Void> stopSale(@PathVariable("id") Long id) {
        requirePositiveId(id);
        boolean result = sessionStopSaleService.stopSale(id);
        if (!result) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        return ResponseEntity.noContent().build();
    }

    /** 查询对外可见场次的座位，支持 format=json（默认数组）与 format=compact（布局+位图）。 */
    @GetMapping("/api/v1/sessions/{id}/seats")
    public ResponseEntity<?> findPublicSeatsBySessionId(
            @PathVariable("id") Long sessionId,
            @RequestParam(name = "format", defaultValue = "json") String format) {
        requirePositiveId(sessionId);
        return sentinelGuard.execute(SentinelRuleConfig.RESOURCE_SEAT_MAP_READ, () -> {
            if ("json".equals(format)) {
                List<TicketSessionSeat> seats = seatQueryService.findPublicSeatsBySessionId(sessionId);
                if (seats == null) {
                    throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
                }
                return ResponseEntity.ok(toSeatResponses(seats));
            }
            if ("compact".equals(format)) {
                CompactSeatMapResponse compact = seatMapService.getCompactPublicSeatMap(sessionId);
                if (compact == null) {
                    throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
                }
                return ResponseEntity.ok(compact);
            }
            throw new IllegalArgumentException("不支持的座位图格式，仅允许 json 或 compact");
        });
    }

    /** 管理员预热已发布或已停售场次的紧凑座位图布局（API-23）。 */
    @PostMapping("/api/v1/admin/sessions/{id}/preheat")
    public ResponseEntity<PreheatSessionResponse> preheat(@PathVariable("id") Long sessionId) {
        requirePositiveId(sessionId);
        PreheatSessionResponse response = seatMapService.preheatSession(sessionId);
        if (response == null) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        return ResponseEntity.ok(response);
    }

    @PatchMapping("/api/v1/admin/sessions/{id}")
    public ResponseEntity<TicketSessionResponse> updateDraftSession(
            @PathVariable("id") Long sessionId,
            @RequestBody UpdateTicketSessionRequest request){
        requirePositiveId(sessionId);
        TicketSession session = ticketSessionService.updateDraft(sessionId , request);
        if(session == null){
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        return ResponseEntity.ok(toSessionResponse(session));
    }
}
