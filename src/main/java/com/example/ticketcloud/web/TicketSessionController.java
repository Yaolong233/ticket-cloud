package com.example.ticketcloud.web;

import com.example.ticketcloud.application.SeatInitializationService;
import com.example.ticketcloud.application.SeatQueryService;
import com.example.ticketcloud.application.SessionPublicationService;
import com.example.ticketcloud.application.SessionStopSaleService;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.web.dto.CreateSessionSeatRequest;
import com.example.ticketcloud.web.dto.CreateTicketSessionRequest;
import com.example.ticketcloud.web.dto.InitializeSessionSeatsRequest;
import com.example.ticketcloud.web.dto.TicketSessionSeatResponse;
import jakarta.validation.Valid;
import org.apache.ibatis.annotations.Param;
import org.springframework.dao.DuplicateKeyException;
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
    private final SeatQueryService seatQueryService;
    private final SessionPublicationService sessionPublicationService;
    private final SessionStopSaleService sessionStopSaleService;
    TicketSessionController(
            SeatInitializationService seatInitializationService,
            SeatQueryService seatQueryService,
            SessionPublicationService sessionPublicationService,
            SessionStopSaleService sessionStopSaleService) {
        this.seatInitializationService = seatInitializationService;
        this.seatQueryService = seatQueryService;
        this.sessionPublicationService = sessionPublicationService;
        this.sessionStopSaleService = sessionStopSaleService;
    }
    private List<TicketSessionSeatResponse> toSeatResponses(
            List<TicketSessionSeat> seats){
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
        }catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "座位编号或位置重复，请检查提交的座位列表",
                    exception
            );
        }
            if(seatCount == null){
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("seatCount", seatCount));
        }
    @GetMapping("/api/dev/sessions/{id}/seats")
    public ResponseEntity<List<TicketSessionSeatResponse>> findSeatsBySessionId(
            @PathVariable("id") Long sessionId){
        List<TicketSessionSeat> seats = seatQueryService.findBySessionId(sessionId);
        if(seats == null){
            return ResponseEntity.notFound().build();
        }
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
        return ResponseEntity.ok(responses);
    }
    @PostMapping("/api/v1/admin/sessions/{id}/publish")
    public ResponseEntity<Void> publish(@PathVariable("id") Long sessionId){
        try {
            boolean result = sessionPublicationService.publish(sessionId);
            if(result){
                return ResponseEntity.noContent().build();
            }
            return ResponseEntity.notFound().build();}
        catch (BusinessConflictException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, exception.getMessage(), exception);
        }

    }
    @PostMapping("/api/v1/admin/sessions/{id}/stop-sale")
    public ResponseEntity<Void> stopSale(@PathVariable ("id") Long id){
        boolean result;
        try{
            result = sessionStopSaleService.stopSale(id);
            if (result){
                return ResponseEntity.noContent().build();
            }else{
                return ResponseEntity.notFound().build();
            }
        } catch (BusinessConflictException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    exception.getMessage(),
                    exception
            );
        }
    }

    @GetMapping("/api/v1/sessions/{id}/seats")
    public ResponseEntity<List<TicketSessionSeatResponse>> findPublicSeatsBySessionId(
            @PathVariable("id") Long sessionId) {

        List<TicketSessionSeat> seats =
                seatQueryService.findPublicSeatsBySessionId(sessionId);

        if (seats == null) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(toSeatResponses(seats));
    }

}
