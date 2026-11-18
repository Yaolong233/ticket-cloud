package com.example.ticketcloud.web.dto;

/** 返回客户端可见的场次座位信息。 */
public class TicketSessionSeatResponse {
    private String id;
    private String sessionId;
    private String zoneCode;
    private String zoneName;
    private Integer rowNo;
    private String seatLabel;
    private Integer segmentNo;
    private Integer positionNo;
    private Integer seatOffset;
    private String price;
    private String status;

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
    public String getPrice() {
        return price;
    }

    /** 设置座位价格。 */
    public void setPrice(String price) {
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
}
