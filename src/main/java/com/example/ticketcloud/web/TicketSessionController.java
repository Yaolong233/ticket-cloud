package com.example.ticketcloud.web;

import com.example.ticketcloud.application.SeatInitializationService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.web.dto.CreateSessionSeatRequest;
import com.example.ticketcloud.web.dto.CreateTicketSessionRequest;
import com.example.ticketcloud.web.dto.InitializeSessionSeatsRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
public class TicketSessionController {
    private final SeatInitializationService seatInitializationService;
    TicketSessionController(SeatInitializationService seatInitializationService){
        this.seatInitializationService = seatInitializationService;
    }
    @PostMapping("/api/dev/sessions/{id}/seats")
    public ResponseEntity<Map<String , Integer>> initializeSeats(@PathVariable("id")Long sessionId , @Valid @RequestBody InitializeSessionSeatsRequest request){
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
        Integer seatCount;

        try {
            seatCount = seatInitializationService.initialize(sessionId, seats);
        } catch (BusinessConflictException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    exception.getMessage(),
                    exception
            );
        }
            if(seatCount == null){
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("seatCount", seatCount));
        }

}
