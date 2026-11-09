package com.example.ticketcloud.booking.model;

import java.math.BigDecimal;

public class TicketOrderItem {
    private Long id;
    private Long orderId;
    private Long sessionSeatId;
    private String seatLabel;
    private BigDecimal dealPrice;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public Long getSessionSeatId() {
        return sessionSeatId;
    }

    public void setSessionSeatId(Long sessionSeatId) {
        this.sessionSeatId = sessionSeatId;
    }

    public String getSeatLabel() {
        return seatLabel;
    }

    public void setSeatLabel(String seatLabel) {
        this.seatLabel = seatLabel;
    }

    public BigDecimal getDealPrice() {
        return dealPrice;
    }

    public void setDealPrice(BigDecimal dealPrice) {
        this.dealPrice = dealPrice;
    }
}
