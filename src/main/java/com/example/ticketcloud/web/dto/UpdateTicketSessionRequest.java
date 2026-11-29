package com.example.ticketcloud.web.dto;

import java.time.Instant;

public class UpdateTicketSessionRequest {
    private String venueName;
    private Instant startTime;
    private Instant saleStartTime;
    private Instant saleEndTime;
    private Integer maxBuyLimit;
    private boolean venueNamePresent;
    private boolean startTimePresent;
    private boolean saleStartTimePresent;
    private boolean saleEndTimePresent;
    private boolean maxBuyLimitPresent;

    public String getVenueName() {
        return venueName;
    }

    public void setVenueName(String venueName) {
        this.venueName = venueName;
        this.venueNamePresent = true;
    }

    public Instant getStartTime() {
        return startTime;
    }

    public void setStartTime(Instant startTime) {
        this.startTime = startTime;
        this.startTimePresent = true;
    }

    public Instant getSaleStartTime() {
        return saleStartTime;
    }

    public void setSaleStartTime(Instant saleStartTime) {
        this.saleStartTime = saleStartTime;
        this.saleStartTimePresent = true;
    }

    public Instant getSaleEndTime() {
        return saleEndTime;
    }

    public void setSaleEndTime(Instant saleEndTime) {
        this.saleEndTime = saleEndTime;
        this.saleEndTimePresent = true;
    }

    public Integer getMaxBuyLimit() {
        return maxBuyLimit;
    }

    public void setMaxBuyLimit(Integer maxBuyLimit) {
        this.maxBuyLimit = maxBuyLimit;
        this.maxBuyLimitPresent = true;
    }

    public boolean isVenueNamePresent() {
        return venueNamePresent;
    }

    public void setVenueNamePresent(boolean venueNamePresent) {
        this.venueNamePresent = venueNamePresent;
        this.venueNamePresent = true;
    }

    public boolean isStartTimePresent() {
        return startTimePresent;
    }

    public void setStartTimePresent(boolean startTimePresent) {
        this.startTimePresent = startTimePresent;
    }

    public boolean isSaleStartTimePresent() {
        return saleStartTimePresent;
    }

    public void setSaleStartTimePresent(boolean saleStartTimePresent) {
        this.saleStartTimePresent = saleStartTimePresent;
    }

    public boolean isSaleEndTimePresent() {
        return saleEndTimePresent;
    }

    public void setSaleEndTimePresent(boolean saleEndTimePresent) {
        this.saleEndTimePresent = saleEndTimePresent;
    }

    public boolean isMaxBuyLimitPresent() {
        return maxBuyLimitPresent;
    }

    public void setMaxBuyLimitPresent(boolean maxBuyLimitPresent) {
        this.maxBuyLimitPresent = maxBuyLimitPresent;
    }
}
