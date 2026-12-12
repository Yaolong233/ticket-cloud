package com.example.ticketcloud.waitlist.service;

import com.example.ticketcloud.waitlist.model.TicketWaitlist;

/** 候补申请结果，区分新建（created=true）与幂等命中原记录（created=false）。 */
public record WaitlistPlacementResult(TicketWaitlist waitlist, boolean created) {
}
