package com.example.ticketcloud.booking.model;

import java.math.BigDecimal;

/** 保存一条订单座位明细记录的数据。 */
public class TicketOrderItem {
    private Long id;
    private Long orderId;
    private Long sessionSeatId;
    private String seatLabel;
    private BigDecimal dealPrice;

    /** 读取编号。 */
    public Long getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 读取所属订单编号。 */
    public Long getOrderId() {
        return orderId;
    }

    /** 设置所属订单编号。 */
    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    /** 读取场次座位编号。 */
    public Long getSessionSeatId() {
        return sessionSeatId;
    }

    /** 设置场次座位编号。 */
    public void setSessionSeatId(Long sessionSeatId) {
        this.sessionSeatId = sessionSeatId;
    }

    /** 读取展示座号。 */
    public String getSeatLabel() {
        return seatLabel;
    }

    /** 设置展示座号。 */
    public void setSeatLabel(String seatLabel) {
        this.seatLabel = seatLabel;
    }

    /** 读取座位成交价。 */
    public BigDecimal getDealPrice() {
        return dealPrice;
    }

    /** 设置座位成交价。 */
    public void setDealPrice(BigDecimal dealPrice) {
        this.dealPrice = dealPrice;
    }
}
