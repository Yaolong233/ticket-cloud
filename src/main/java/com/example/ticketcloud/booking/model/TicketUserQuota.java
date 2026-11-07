package com.example.ticketcloud.booking.model;

public class TicketUserQuota {
    private Long userId;
    private Long sessionId;
    private Integer heldCount;
    private Integer paidCount;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public void setSessionId(Long sessionId) {
        this.sessionId = sessionId;
    }

    public Integer getHeldCount() {
        return heldCount;
    }

    public void setHeldCount(Integer heldCount) {
        this.heldCount = heldCount;
    }

    public Integer getPaidCount() {
        return paidCount;
    }

    public void setPaidCount(Integer paidCount) {
        this.paidCount = paidCount;
    }
}
