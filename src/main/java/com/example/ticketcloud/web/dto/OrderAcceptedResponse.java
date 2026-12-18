package com.example.ticketcloud.web.dto;

import java.util.List;

/** 热门场次异步建单削峰 202 Accepted 排队响应（TASK-28）。 */
public record OrderAcceptedResponse(
        String status,
        String idempotencyKey,
        String sessionId,
        List<String> seatIds,
        String message
) {
}
