package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.apache.ibatis.annotations.Insert;

import java.time.Instant;

public class CreateTicketSessionRequest {
    @NotBlank
    @Size(max = 200)
    private String venueName;

    @NotNull
    private Instant startTime;

    @NotNull
    private Instant saleStartTime;

    @NotNull
    private Instant saleEndTime;

    @NotNull
    @Positive
    private Integer maxBuyLimit;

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

    public Integer getMaxBuyLimit() {
        return maxBuyLimit;
    }

    public void setMaxBuyLimit(int maxBuyLimit) {
        this.maxBuyLimit = maxBuyLimit;
    }
}
