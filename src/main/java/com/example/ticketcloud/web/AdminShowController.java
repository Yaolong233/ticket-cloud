package com.example.ticketcloud.web;


import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.web.dto.*;
import jakarta.validation.Valid;
import org.springframework.core.SpringVersion;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneOffset;

@RestController
public class AdminShowController {
    private final TicketShowService ticketShowService;
    private final TicketSessionService ticketSessionService;

    public AdminShowController(TicketShowService ticketShowService, TicketSessionService ticketSessionService) {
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

    @PostMapping("/api/v1/admin/shows")
    public ResponseEntity<TicketShowResponse> createShow(@Valid @RequestBody CreateTicketShowRequest request){
        TicketShow show = ticketShowService.create(
                request.getTitle(),
                request.getDescription(),
                request.getPosterUrl()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(toShowResponse(show));
    }

    @PatchMapping("/api/v1/admin/shows/{id}")
    public ResponseEntity<TicketShowResponse> updateShow(@PathVariable("id") Long id , @RequestBody UpdateTicketShowRequest request){
        requirePositiveId(id);
        TicketShow show = ticketShowService.update(id , request);
        if (show == null) {
            throw new ResourceNotFoundException(ErrorCode.SHOW_NOT_FOUND, "演出不存在");
        }
        return ResponseEntity.ok(toShowResponse(show));
    }

    @PostMapping("/api/v1/admin/shows/{id}/sessions")
    public ResponseEntity<TicketSessionResponse> createSession(@PathVariable("id") Long showId , @Valid @RequestBody CreateTicketSessionRequest request){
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
}
