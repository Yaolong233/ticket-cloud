package com.example.ticketcloud.catalog.model;

import java.time.LocalDateTime;

/** 保存一条演出场次记录的数据。 */
public class TicketSession {
    private Long id;
    private Long showId;
    private String venueName;
    private LocalDateTime startTime;
    private  LocalDateTime saleStartTime;
    private LocalDateTime saleEndTime;
    private String status;
    private int maxBuyLimit;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /** 读取编号。 */
    public Long getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 读取演出编号。 */
    public Long getShowId() {
        return showId;
    }

    /** 设置演出编号。 */
    public void setShowId(Long showId) {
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
    public LocalDateTime getStartTime() {
        return startTime;
    }

    /** 读取售票结束时间。 */
    public LocalDateTime getSaleEndTime() {
        return saleEndTime;
    }

    /** 设置售票结束时间。 */
    public void setSaleEndTime(LocalDateTime saleEndTime) {
        this.saleEndTime = saleEndTime;
    }

    /** 设置开演时间。 */
    public void setStartTime(LocalDateTime startTime) {
        this.startTime = startTime;
    }

    /** 读取售票开始时间。 */
    public LocalDateTime getSaleStartTime() {
        return saleStartTime;
    }

    /** 设置售票开始时间。 */
    public void setSaleStartTime(LocalDateTime saleStartTime) {
        this.saleStartTime = saleStartTime;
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

    /** 读取创建时间。 */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 读取最后更新时间。 */
    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** 设置最后更新时间。 */
    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
