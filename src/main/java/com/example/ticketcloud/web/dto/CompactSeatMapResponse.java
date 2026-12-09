package com.example.ticketcloud.web.dto;

import java.time.Instant;
import java.util.List;

/** 紧凑座位图响应（API-09 format=compact）：静态布局与 Base64 可售位图分离。 */
public record CompactSeatMapResponse(
        int layoutVersion,
        int seatCount,
        Instant asOf,
        String availability,
        List<SeatLayoutItem> layout) {

    /** 单个座位的不可变静态布局信息。 */
    public record SeatLayoutItem(
            String id,
            String zoneCode,
            String zoneName,
            Integer rowNo,
            Integer segmentNo,
            Integer positionNo,
            Integer seatOffset,
            String seatLabel,
            String price) {
    }
}
