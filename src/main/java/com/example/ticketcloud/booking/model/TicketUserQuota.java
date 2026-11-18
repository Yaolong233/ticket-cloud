package com.example.ticketcloud.booking.model;

/** 保存一条用户在单个场次的购票额度记录的数据。 */
public class TicketUserQuota {
    private Long userId;
    private Long sessionId;
    private Integer heldCount;
    private Integer paidCount;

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

    /** 读取待支付订单占用的票数。 */
    public Integer getHeldCount() {
        return heldCount;
    }

    /** 设置待支付订单占用的票数。 */
    public void setHeldCount(Integer heldCount) {
        this.heldCount = heldCount;
    }

    /** 读取已支付的票数。 */
    public Integer getPaidCount() {
        return paidCount;
    }

    /** 设置已支付的票数。 */
    public void setPaidCount(Integer paidCount) {
        this.paidCount = paidCount;
    }
}
