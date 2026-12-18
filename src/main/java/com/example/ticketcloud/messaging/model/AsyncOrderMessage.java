package com.example.ticketcloud.messaging.model;

import java.util.List;

/** RocketMQ 异步建单削峰消息载荷（TASK-28）。 */
public record AsyncOrderMessage(
        int schemaVersion,
        Long userId,
        Long sessionId,
        List<Long> seatIds,
        String idempotencyKey,
        String requestHash
) {
}
