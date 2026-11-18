package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;

/** 携带订单和本次是否新建的标记，供接口选择响应状态码。 */
public record OrderPlacementResult(
        TicketOrder order,
        boolean created
) {
}