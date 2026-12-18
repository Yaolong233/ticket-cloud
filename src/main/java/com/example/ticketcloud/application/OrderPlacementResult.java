package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;

import java.util.List;

/** 携带订单、本次是否新建以及是否进入异步削峰排队的标记，供接口选择 201 / 200 / 202 状态码。 */
public record OrderPlacementResult(
        TicketOrder order,
        boolean created,
        boolean queued,
        String idempotencyKey,
        Long sessionId,
        List<Long> seatIds
) {
    public OrderPlacementResult(TicketOrder order, boolean created) {
        this(order, created, false, null, null, null);
    }

    public static OrderPlacementResult queued(String idempotencyKey, Long sessionId, List<Long> seatIds) {
        return new OrderPlacementResult(null, false, true, idempotencyKey, sessionId, seatIds);
    }
}
