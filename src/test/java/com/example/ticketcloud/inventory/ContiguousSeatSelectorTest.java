package com.example.ticketcloud.inventory;

import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import com.example.ticketcloud.inventory.service.ContiguousSeatSelector;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖自动连座滑动窗口选择器的全部边界场景（TASK-13）。 */
class ContiguousSeatSelectorTest {

    private final ContiguousSeatSelector selector = new ContiguousSeatSelector();

    private TicketSessionSeat seat(long id, int rowNo, int segmentNo, int positionNo, String status) {
        TicketSessionSeat s = new TicketSessionSeat();
        s.setId(id);
        s.setZoneCode("A");
        s.setRowNo(rowNo);
        s.setSegmentNo(segmentNo);
        s.setPositionNo(positionNo);
        s.setStatus(status);
        return s;
    }

    @Test
    void shouldPickFirstContiguousWindowInSameRowAndSegment() {
        List<TicketSessionSeat> seats = List.of(
                seat(1L, 1, 1, 1, "SOLD"),
                seat(2L, 1, 1, 2, "AVAILABLE"),
                seat(3L, 1, 1, 3, "AVAILABLE"),
                seat(4L, 1, 1, 4, "AVAILABLE"),
                seat(5L, 1, 1, 5, "AVAILABLE")
        );

        List<TicketSessionSeat> picked = selector.select(seats, 3);
        assertEquals(List.of(2L, 3L, 4L), picked.stream().map(TicketSessionSeat::getId).toList());
    }

    @Test
    void shouldNotCrossRows() {
        List<TicketSessionSeat> seats = List.of(
                seat(1L, 1, 1, 1, "AVAILABLE"),
                seat(2L, 2, 1, 2, "AVAILABLE"),
                seat(3L, 2, 1, 3, "AVAILABLE")
        );

        List<TicketSessionSeat> picked = selector.select(seats, 2);
        assertEquals(List.of(2L, 3L), picked.stream().map(TicketSessionSeat::getId).toList());
    }

    @Test
    void shouldNotCrossAisleSegment() {
        List<TicketSessionSeat> seats = List.of(
                seat(1L, 1, 1, 1, "AVAILABLE"),
                seat(2L, 1, 2, 2, "AVAILABLE"),
                seat(3L, 1, 2, 3, "AVAILABLE")
        );

        List<TicketSessionSeat> picked = selector.select(seats, 2);
        assertEquals(List.of(2L, 3L), picked.stream().map(TicketSessionSeat::getId).toList());
    }

    @Test
    void shouldBreakOnPositionGap() {
        List<TicketSessionSeat> seats = List.of(
                seat(1L, 1, 1, 1, "AVAILABLE"),
                seat(2L, 1, 1, 3, "AVAILABLE"),
                seat(3L, 1, 1, 4, "AVAILABLE")
        );

        List<TicketSessionSeat> picked = selector.select(seats, 2);
        assertEquals(List.of(2L, 3L), picked.stream().map(TicketSessionSeat::getId).toList());
    }

    @Test
    void shouldBreakOnHeldOrSoldSeatAndReturnEmptyIfNotEnough() {
        List<TicketSessionSeat> seats = List.of(
                seat(1L, 1, 1, 1, "AVAILABLE"),
                seat(2L, 1, 1, 2, "HELD"),
                seat(3L, 1, 1, 3, "AVAILABLE"),
                seat(4L, 1, 1, 4, "SOLD"),
                seat(5L, 1, 1, 5, "AVAILABLE")
        );

        assertTrue(selector.select(seats, 2).isEmpty());
        assertEquals(List.of(1L), selector.select(seats, 1).stream().map(TicketSessionSeat::getId).toList());
    }

    @Test
    void shouldSupportNeedCountBoundariesAndRejectInvalidCount() {
        List<TicketSessionSeat> seats = List.of(
                seat(1L, 1, 1, 1, "AVAILABLE"),
                seat(2L, 1, 1, 2, "AVAILABLE"),
                seat(3L, 1, 1, 3, "AVAILABLE"),
                seat(4L, 1, 1, 4, "AVAILABLE")
        );

        assertEquals(4, selector.select(seats, 4).size());
        assertTrue(selector.select(List.of(), 1).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> selector.select(seats, 0));
        assertThrows(IllegalArgumentException.class, () -> selector.select(seats, 5));
    }
}
