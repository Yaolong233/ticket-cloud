package com.example.ticketcloud.web.dto;

import java.time.Instant;

/** 返回客户端可见的订单信息。 */
public class TicketOrderResponse {
    private String id;
    private String sessionId;
    private String status;
    private Integer seatCount;
    private String totalAmount;
    private Instant expireTime;
    private String showTitle;
    private String venueName;
    private Instant sessionStartTime;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String userId;
    /** 读取编号。 */
    public String getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(String id) {
        this.id = id;
    }

    /** 读取场次编号。 */
    public String getSessionId() {
        return sessionId;
    }

    /** 设置场次编号。 */
    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    /** 读取状态。 */
    public String getStatus() {
        return status;
    }

    /** 设置状态。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 读取订单座位数。 */
    public Integer getSeatCount() {
        return seatCount;
    }

    /** 设置订单座位数。 */
    public void setSeatCount(Integer seatCount) {
        this.seatCount = seatCount;
    }

    /** 读取订单总金额。 */
    public String getTotalAmount() {
        return totalAmount;
    }

    /** 设置订单总金额。 */
    public void setTotalAmount(String totalAmount) {
        this.totalAmount = totalAmount;
    }

    /** 读取订单付款截止时间。 */
    public Instant getExpireTime() {
        return expireTime;
    }

    /** 设置订单付款截止时间。 */
    public void setExpireTime(Instant expireTime) {
        this.expireTime = expireTime;
    }

    /** 读取下单时记录的演出名称。 */
    public String getShowTitle() {
        return showTitle;
    }

    /** 设置下单时记录的演出名称。 */
    public void setShowTitle(String showTitle) {
        this.showTitle = showTitle;
    }

    /** 读取场馆名称。 */
    public String getVenueName() {
        return venueName;
    }

    /** 设置场馆名称。 */
    public void setVenueName(String venueName) {
        this.venueName = venueName;
    }

    /** 读取下单时记录的开演时间。 */
    public Instant getSessionStartTime() {
        return sessionStartTime;
    }

    /** 设置下单时记录的开演时间。 */
    public void setSessionStartTime(Instant sessionStartTime) {
        this.sessionStartTime = sessionStartTime;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }
}
