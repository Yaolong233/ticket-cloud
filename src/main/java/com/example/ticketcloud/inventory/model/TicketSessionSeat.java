package com.example.ticketcloud.inventory.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 保存一条场次座位记录的数据。 */
public class TicketSessionSeat {
    private Long id;
    private Long sessionId;

    private String zoneCode;
    private String zoneName;
    private Integer rowNo;
    private String seatLabel;
    private Integer segmentNo;
    private Integer positionNo;
    private Integer seatOffset;

    private BigDecimal price;
    private String status;
    private Long currentOrderId;
    private LocalDateTime holdUntil;

    /** 读取编号。 */
    public Long getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 读取场次编号。 */
    public Long getSessionId() {
        return sessionId;
    }

    /** 设置场次编号。 */
    public void setSessionId(Long sessionId) {
        this.sessionId = sessionId;
    }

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

    /** 读取场次座位图中的编号。 */
    public Integer getSeatOffset() {
        return seatOffset;
    }

    /** 设置场次座位图中的编号。 */
    public void setSeatOffset(Integer seatOffset) {
        this.seatOffset = seatOffset;
    }

    /** 读取座位价格。 */
    public BigDecimal getPrice() {
        return price;
    }

    /** 设置座位价格。 */
    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    /** 读取状态。 */
    public String getStatus() {
        return status;
    }

    /** 设置状态。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 读取当前占用座位的订单编号。 */
    public Long getCurrentOrderId() {
        return currentOrderId;
    }

    /** 设置当前占用座位的订单编号。 */
    public void setCurrentOrderId(Long currentOrderId) {
        this.currentOrderId = currentOrderId;
    }

    /** 读取座位占用截止时间。 */
    public LocalDateTime getHoldUntil() {
        return holdUntil;
    }

    /** 设置座位占用截止时间。 */
    public void setHoldUntil(LocalDateTime holdUntil) {
        this.holdUntil = holdUntil;
    }
}
