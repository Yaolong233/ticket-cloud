package com.example.ticketcloud.web.dto;

import java.time.Instant;

/** 候补申请响应 DTO（API-24 ~ API-26）。 */
public record WaitlistResponse(
        String id,
        String sessionId,
        String zoneCode,
        Integer needCount,
        String status,
        String terminalReason,
        String fulfilledOrderId,
        Instant expireTime,
        Instant createdAt) {
}
