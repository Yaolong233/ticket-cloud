package com.example.ticketcloud.inventory.service;

import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 在同区已按 (rowNo, segmentNo, positionNo, id) 排好序的座位中，用滑动窗口选择首个连续可售窗口。 */
@Component
public class ContiguousSeatSelector {

    /** 选择 needCount (1~4) 个同排、同段（不跨过道）、位置号严格连续的 AVAILABLE 座位；找不到返回空列表。 */
    public List<TicketSessionSeat> select(List<TicketSessionSeat> zoneSeats, int needCount) {
        if (needCount < 1 || needCount > 4) {
            throw new IllegalArgumentException("自动连座张数必须在 1 到 4 之间");
        }
        if (zoneSeats == null || zoneSeats.isEmpty()) {
            return List.of();
        }

        List<TicketSessionSeat> window = new ArrayList<>(needCount);
        for (TicketSessionSeat seat : zoneSeats) {
            if (seat == null || !"AVAILABLE".equals(seat.getStatus())) {
                window.clear();
                continue;
            }
            if (!window.isEmpty()) {
                TicketSessionSeat prev = window.get(window.size() - 1);
                boolean contiguous = Objects.equals(seat.getRowNo(), prev.getRowNo())
                        && Objects.equals(seat.getSegmentNo(), prev.getSegmentNo())
                        && seat.getPositionNo() != null
                        && prev.getPositionNo() != null
                        && seat.getPositionNo() == prev.getPositionNo() + 1;
                if (!contiguous) {
                    window.clear();
                }
            }
            window.add(seat);
            if (window.size() == needCount) {
                return List.copyOf(window);
            }
        }
        return List.of();
    }
}
