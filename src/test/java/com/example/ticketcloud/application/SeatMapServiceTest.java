package com.example.ticketcloud.application;

import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 验证紧凑座位图 LSB-first 位图编码与偏移量连续性校验（TASK-15）。 */
class SeatMapServiceTest {

    private final SeatMapService seatMapService = new SeatMapService(null, null, null, null);

    private TicketSessionSeat seat(long id, int offset, String status) {
        TicketSessionSeat s = new TicketSessionSeat();
        s.setId(id);
        s.setSessionId(1L);
        s.setZoneCode("A");
        s.setZoneName("前区");
        s.setRowNo(1);
        s.setSegmentNo(1);
        s.setPositionNo(offset + 1);
        s.setSeatOffset(offset);
        s.setSeatLabel("A1-" + (offset + 1));
        s.setPrice(new BigDecimal("99.50"));
        s.setStatus(status);
        return s;
    }

    @Test
    void shouldEncodeKnownVectorsCorrectly() {
        // 1 座可售 -> 0x01 -> "AQ=="
        assertEquals("AQ==", seatMapService.encodeAvailabilityBitmap(List.of(
                seat(1L, 0, "AVAILABLE")
        )));

        // 8 座全可售 -> 0xFF -> "/w=="
        List<TicketSessionSeat> eightAvailable = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            eightAvailable.add(seat(i + 1L, i, "AVAILABLE"));
        }
        assertEquals("/w==", seatMapService.encodeAvailabilityBitmap(eightAvailable));

        // 第 0 和第 2 座可售 -> 0x05 -> "BQ=="
        assertEquals("BQ==", seatMapService.encodeAvailabilityBitmap(List.of(
                seat(1L, 0, "AVAILABLE"),
                seat(2L, 1, "HELD"),
                seat(3L, 2, "AVAILABLE")
        )));
    }

    @Test
    void decodedBitmapShouldMatchEverySeatAvailabilityBitForBit() {
        List<TicketSessionSeat> seats = List.of(
                seat(1L, 0, "AVAILABLE"),
                seat(2L, 1, "SOLD"),
                seat(3L, 2, "HELD"),
                seat(4L, 3, "AVAILABLE"),
                seat(5L, 4, "AVAILABLE"),
                seat(6L, 5, "SOLD"),
                seat(7L, 6, "HELD"),
                seat(8L, 7, "AVAILABLE"),
                seat(9L, 8, "SOLD"),
                seat(10L, 9, "AVAILABLE")
        );

        String encoded = seatMapService.encodeAvailabilityBitmap(seats);
        byte[] decoded = Base64.getDecoder().decode(encoded);
        assertEquals(2, decoded.length);

        for (TicketSessionSeat s : seats) {
            int offset = s.getSeatOffset();
            boolean bitSet = ((decoded[offset / 8] >> (offset % 8)) & 1) == 1;
            assertEquals("AVAILABLE".equals(s.getStatus()), bitSet, "offset=" + offset + " 可售位不匹配");
        }
    }

    @Test
    void shouldRejectNonContiguousOrSparseSeatOffsets() {
        List<TicketSessionSeat> sparse = List.of(
                seat(1L, 0, "AVAILABLE"),
                seat(2L, 2, "AVAILABLE")
        );
        BusinessConflictException ex = assertThrows(
                BusinessConflictException.class,
                () -> seatMapService.encodeAvailabilityBitmap(sparse)
        );
        assertEquals(ErrorCode.STATE_CONFLICT, ex.getErrorCode());
    }
}
