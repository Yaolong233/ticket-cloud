package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;

public record OrderPaymentResult(
        TicketOrder order,
        boolean expired
) {
}
