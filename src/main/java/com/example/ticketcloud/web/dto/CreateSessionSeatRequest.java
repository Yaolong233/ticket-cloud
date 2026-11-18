package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

/** 接收初始化单个座位所需的位置和价格。 */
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

    /** 读取座位区域编号。 */
    public String getZoneCode() {
        return zoneCode;
    }

    /** 设置座位区域编号。 */
    public void setZoneCode(String zoneCode) {
        this.zoneCode = zoneCode;
    }

    /** 读取座位区域名称。 */
    public String getZoneName() {
        return zoneName;
    }

    /** 设置座位区域名称。 */
    public void setZoneName(String zoneName) {
        this.zoneName = zoneName;
    }

    /** 读取排号。 */
    public Integer getRowNo() {
        return rowNo;
    }

    /** 设置排号。 */
    public void setRowNo(Integer rowNo) {
        this.rowNo = rowNo;
    }

    /** 读取展示座号。 */
    public String getSeatLabel() {
        return seatLabel;
    }

    /** 设置展示座号。 */
    public void setSeatLabel(String seatLabel) {
        this.seatLabel = seatLabel;
    }

    /** 读取连续座位段编号。 */
    public Integer getSegmentNo() {
        return segmentNo;
    }

    /** 设置连续座位段编号。 */
    public void setSegmentNo(Integer segmentNo) {
        this.segmentNo = segmentNo;
    }

    /** 读取段内座位位置。 */
    public Integer getPositionNo() {
        return positionNo;
    }

    /** 设置段内座位位置。 */
    public void setPositionNo(Integer positionNo) {
        this.positionNo = positionNo;
    }

    /** 读取座位价格。 */
    public BigDecimal getPrice() {
        return price;
    }

    /** 设置座位价格。 */
    public void setPrice(BigDecimal price) {
        this.price = price;
    }
    // 生成 getter/setter
}
