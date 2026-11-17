package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;

public record OrderPlacementResult(
        TicketOrder order,
        boolean created
) {
}