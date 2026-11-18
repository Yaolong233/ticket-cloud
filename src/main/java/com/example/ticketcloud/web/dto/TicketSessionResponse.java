package com.example.ticketcloud.web.dto;

import java.time.Instant;

/** 返回客户端可见的演出场次信息。 */
public class TicketSessionResponse {
    private String id;
    private String showId;
    private String venueName;
    private Instant startTime;
    private Instant saleStartTime;
    private Instant saleEndTime;
    private String status;
    private int maxBuyLimit;

    /** 读取编号。 */
    public String getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(String id) {
        this.id = id;
    }

    /** 读取演出编号。 */
    public String getShowId() {
        return showId;
    }

    /** 设置演出编号。 */
    public void setShowId(String showId) {
        this.showId = showId;
    }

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

    /** 读取状态。 */
    public String getStatus() {
        return status;
    }

    /** 设置状态。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 读取每用户在本场次的限购数量。 */
    public int getMaxBuyLimit() {
        return maxBuyLimit;
    }

    /** 设置每用户在本场次的限购数量。 */
    public void setMaxBuyLimit(int maxBuyLimit) {
        this.maxBuyLimit = maxBuyLimit;
    }
}
