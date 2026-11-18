package com.example.ticketcloud.booking.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 保存一条订单记录的数据。 */
public class TicketOrder {
    private Long id;
    private Long userId;
    private Long sessionId;
    private String status;
    private Integer seatCount;
    private BigDecimal totalAmount;

    private LocalDateTime expireTime;
    private LocalDateTime paidAt;
    private LocalDateTime closedAt;

    private String idempotencyKey;
    private String requestHash;

    private String showTitle;
    private String venueName;
    private LocalDateTime sessionStartTime;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /** 读取购买请求的幂等键。 */
    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    /** 设置购买请求的幂等键。 */
    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    /** 读取编号。 */
    public Long getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 读取用户编号。 */
    public Long getUserId() {
        return userId;
    }

    /** 设置用户编号。 */
    public void setUserId(Long userId) {
        this.userId = userId;
    }

    /** 读取场次编号。 */
    public Long getSessionId() {
        return sessionId;
    }

    /** 设置场次编号。 */
    public void setSessionId(Long sessionId) {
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
    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    /** 设置订单总金额。 */
    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    /** 读取订单付款截止时间。 */
    public LocalDateTime getExpireTime() {
        return expireTime;
    }

    /** 设置订单付款截止时间。 */
    public void setExpireTime(LocalDateTime expireTime) {
        this.expireTime = expireTime;
    }

    /** 读取支付时间。 */
    public LocalDateTime getPaidAt() {
        return paidAt;
    }

    /** 设置支付时间。 */
    public void setPaidAt(LocalDateTime paidAt) {
        this.paidAt = paidAt;
    }

    /** 读取订单关闭时间。 */
    public LocalDateTime getClosedAt() {
        return closedAt;
    }

    /** 设置订单关闭时间。 */
    public void setClosedAt(LocalDateTime closedAt) {
        this.closedAt = closedAt;
    }

    /** 读取购买内容摘要。 */
    public String getRequestHash() {
        return requestHash;
    }

    /** 设置购买内容摘要。 */
    public void setRequestHash(String requestHash) {
        this.requestHash = requestHash;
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
    public LocalDateTime getSessionStartTime() {
        return sessionStartTime;
    }

    /** 设置下单时记录的开演时间。 */
    public void setSessionStartTime(LocalDateTime sessionStartTime) {
        this.sessionStartTime = sessionStartTime;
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
