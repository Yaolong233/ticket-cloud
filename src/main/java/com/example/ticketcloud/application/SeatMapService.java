package com.example.ticketcloud.application;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.TicketSessionSeatService;
import com.example.ticketcloud.web.dto.CompactSeatMapResponse;
import com.example.ticketcloud.web.dto.PreheatSessionResponse;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** 构建紧凑座位图（静态布局 + LSB-first Base64 可售位图）及场次预热契约。 */
@Service
public class SeatMapService {

    public static final int LAYOUT_VERSION = 1;

    private final SeatQueryService seatQueryService;
    private final TicketSessionService ticketSessionService;
    private final TicketSessionSeatService ticketSessionSeatService;
    private final DatabaseTimeService databaseTimeService;

    public SeatMapService(
            SeatQueryService seatQueryService,
            TicketSessionService ticketSessionService,
            TicketSessionSeatService ticketSessionSeatService,
            DatabaseTimeService databaseTimeService) {
        this.seatQueryService = seatQueryService;
        this.ticketSessionService = ticketSessionService;
        this.ticketSessionSeatService = ticketSessionSeatService;
        this.databaseTimeService = databaseTimeService;
    }

    /** 将按 seat_offset 升序排列的座位列表编码为低位优先（LSB-first）Base64 可售位图。 */
    public String encodeAvailabilityBitmap(List<TicketSessionSeat> orderedSeats) {
        if (orderedSeats == null || orderedSeats.isEmpty()) {
            return "";
        }
        int seatCount = orderedSeats.size();
        byte[] bitmap = new byte[(seatCount + 7) / 8];
        for (int i = 0; i < seatCount; i++) {
            TicketSessionSeat seat = orderedSeats.get(i);
            if (seat == null || seat.getSeatOffset() == null || seat.getSeatOffset() != i) {
                throw new BusinessConflictException("场次座位偏移量不连续，不支持紧凑格式", ErrorCode.STATE_CONFLICT);
            }
            if ("AVAILABLE".equals(seat.getStatus())) {
                bitmap[i / 8] |= (byte) (1 << (i % 8));
            }
        }
        return Base64.getEncoder().encodeToString(bitmap);
    }

    /** 查询对外可见场次的紧凑座位图；场次不存在或未公开返回 null。 */
    public CompactSeatMapResponse getCompactPublicSeatMap(Long sessionId) {
        List<TicketSessionSeat> seats = seatQueryService.findPublicSeatsBySessionId(sessionId);
        if (seats == null) {
            return null;
        }
        Instant asOf = databaseTimeService.currentUtcTime().toInstant(ZoneOffset.UTC);
        String availability = encodeAvailabilityBitmap(seats);
        List<CompactSeatMapResponse.SeatLayoutItem> layout = toLayoutItems(seats);
        return new CompactSeatMapResponse(LAYOUT_VERSION, seats.size(), asOf, availability, layout);
    }

    /** 校验并预热已发布或已停售场次的座位布局（M2 TASK-16 将在此写入 Redis）。 */
    public PreheatSessionResponse preheatSession(Long sessionId) {
        TicketSession session = ticketSessionService.findById(sessionId);
        if (session == null) {
            return null;
        }
        if (!"PUBLISHED".equals(session.getStatus()) && !"STOPPED".equals(session.getStatus())) {
            throw new BusinessConflictException("仅已发布或已停售场次允许预热", ErrorCode.STATE_CONFLICT);
        }
        List<TicketSessionSeat> seats = ticketSessionSeatService.findBySessionId(sessionId);
        encodeAvailabilityBitmap(seats);
        return new PreheatSessionResponse(sessionId.toString(), LAYOUT_VERSION, seats.size());
    }

    private List<CompactSeatMapResponse.SeatLayoutItem> toLayoutItems(List<TicketSessionSeat> seats) {
        List<CompactSeatMapResponse.SeatLayoutItem> items = new ArrayList<>(seats.size());
        for (TicketSessionSeat seat : seats) {
            items.add(new CompactSeatMapResponse.SeatLayoutItem(
                    seat.getId().toString(),
                    seat.getZoneCode(),
                    seat.getZoneName(),
                    seat.getRowNo(),
                    seat.getSegmentNo(),
                    seat.getPositionNo(),
                    seat.getSeatOffset(),
                    seat.getSeatLabel(),
                    seat.getPrice().toPlainString()
            ));
        }
        return items;
    }
}
