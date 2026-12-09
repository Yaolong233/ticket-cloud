package com.example.ticketcloud.web.dto;

/** 管理端场次预热响应（API-23）。 */
public record PreheatSessionResponse(
        String sessionId,
        int layoutVersion,
        int seatCount) {
}
