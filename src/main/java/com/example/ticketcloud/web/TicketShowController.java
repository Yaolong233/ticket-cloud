package com.example.ticketcloud.web;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.catalog.service.TicketShowService;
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


@RestController
public class TicketShowController {
    private final TicketShowService ticketShowService;
    private final TicketSessionService ticketSessionService;
    TicketShowController(TicketShowService ticketShowService , TicketSessionService ticketSessionService){
        this.ticketShowService = ticketShowService;
        this.ticketSessionService = ticketSessionService;
    }
    @GetMapping("/api/dev/shows/{id}")
    private ResponseEntity<TicketShowResponse> findById(@PathVariable("id") Long id){
        TicketShow show = ticketShowService.findById(id);
        TicketShowResponse response = new TicketShowResponse();
        if(show == null){
            return ResponseEntity.notFound().build();
        }
        response.setId(show.getId().toString());
        response.setTitle(show.getTitle());
        response.setPosterUrl(show.getPosterUrl());
        response.setDescription(show.getDescription());
        return ResponseEntity.ok(response);
    }
    @GetMapping("/api/dev/shows/{id}/sessions")
    private ResponseEntity<List<TicketSessionResponse>> findByShowId(@PathVariable("id") Long id){
        List<TicketSession> ticketSessions = ticketSessionService.findByShowId(id);
        if(ticketSessions == null){
            return ResponseEntity.notFound().build();
        }
        List<TicketSessionResponse> ticketSessionsResponses = new ArrayList<TicketSessionResponse>();
        for(TicketSession ticketSession : ticketSessions){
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
    @PostMapping("/api/dev/shows")
    public ResponseEntity<TicketShowResponse> create(@Valid @RequestBody  CreateTicketShowRequest request){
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
}
