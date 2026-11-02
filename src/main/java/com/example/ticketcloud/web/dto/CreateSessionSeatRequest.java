package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public class CreateSessionSeatRequest {
    @NotBlank
    @Size(max = 32)
    private String zoneCode;

    @NotBlank
    @Size(max = 100)
    private String zoneName;

    @NotNull
    @Positive
    private Integer rowNo;

    @NotBlank
    @Size(max = 32)
    private String seatLabel;

    @NotNull
    @Positive
    private Integer segmentNo;

    @NotNull
    @Positive
    private Integer positionNo;

    @NotNull
    @DecimalMin("0.01")
    @DecimalMax("999999.99")
    @Digits(integer = 6, fraction = 2)
    private BigDecimal price;

    public String getZoneCode() {
        return zoneCode;
    }

    public void setZoneCode(String zoneCode) {
        this.zoneCode = zoneCode;
    }

    public String getZoneName() {
        return zoneName;
    }

    public void setZoneName(String zoneName) {
        this.zoneName = zoneName;
    }

    public Integer getRowNo() {
        return rowNo;
    }

    public void setRowNo(Integer rowNo) {
        this.rowNo = rowNo;
    }

    public String getSeatLabel() {
        return seatLabel;
    }

    public void setSeatLabel(String seatLabel) {
        this.seatLabel = seatLabel;
    }

    public Integer getSegmentNo() {
        return segmentNo;
    }

    public void setSegmentNo(Integer segmentNo) {
        this.segmentNo = segmentNo;
    }

    public Integer getPositionNo() {
        return positionNo;
    }

    public void setPositionNo(Integer positionNo) {
        this.positionNo = positionNo;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }
    // 生成 getter/setter
}
