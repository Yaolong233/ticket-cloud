package com.example.ticketcloud.web.dto;

import org.apache.ibatis.annotations.Insert;

import java.time.Instant;

public class CreateTicketSessionRequest {
    private String venueName;
    private Instant startTime;
    private Instant saleStartTime;
    private Instant saleEndTime;
    private int maxBuyLimit;

    public String getVenueName() {
        return venueName;
    }

    public void setVenueName(String venueName) {
        this.venueName = venueName;
    }

    public Instant getStartTime() {
        return startTime;
    }

    public void setStartTime(Instant startTime) {
        this.startTime = startTime;
    }

    public Instant getSaleStartTime() {
        return saleStartTime;
    }

    public void setSaleStartTime(Instant saleStartTime) {
        this.saleStartTime = saleStartTime;
    }

    public Instant getSaleEndTime() {
        return saleEndTime;
    }

    public void setSaleEndTime(Instant saleEndTime) {
        this.saleEndTime = saleEndTime;
    }

    public int getMaxBuyLimit() {
        return maxBuyLimit;
    }

    public void setMaxBuyLimit(int maxBuyLimit) {
        this.maxBuyLimit = maxBuyLimit;
    }
}
