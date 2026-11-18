package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.apache.ibatis.annotations.Insert;

import java.time.Instant;

/** 接收新建场次的场馆、时间和限购信息。 */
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

    /** 读取场馆名称。 */
    public String getVenueName() {
        return venueName;
    }

    /** 设置场馆名称。 */
    public void setVenueName(String venueName) {
        this.venueName = venueName;
    }

    /** 读取开演时间。 */
    public Instant getStartTime() {
        return startTime;
    }

    /** 设置开演时间。 */
    public void setStartTime(Instant startTime) {
        this.startTime = startTime;
    }

    /** 读取售票开始时间。 */
    public Instant getSaleStartTime() {
        return saleStartTime;
    }

    /** 设置售票开始时间。 */
    public void setSaleStartTime(Instant saleStartTime) {
        this.saleStartTime = saleStartTime;
    }

    /** 读取售票结束时间。 */
    public Instant getSaleEndTime() {
        return saleEndTime;
    }

    /** 设置售票结束时间。 */
    public void setSaleEndTime(Instant saleEndTime) {
        this.saleEndTime = saleEndTime;
    }

    /** 读取每用户在本场次的限购数量。 */
    public Integer getMaxBuyLimit() {
        return maxBuyLimit;
    }

    /** 设置每用户在本场次的限购数量。 */
    public void setMaxBuyLimit(int maxBuyLimit) {
        this.maxBuyLimit = maxBuyLimit;
    }
}
