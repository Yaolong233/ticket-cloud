package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 接收手动选座时提交的场次和座位编号。 */
public class CreateOrderRequest {

    @NotBlank
    @Pattern(regexp = "[1-9][0-9]{0,18}")
    private String sessionId;

    @NotNull
    @Size(min = 1, max = 4)
    private List<@NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}") String> seatIds;

    // 生成 getter 和 setter

    /** 读取场次编号。 */
    public String getSessionId() {
        return sessionId;
    }

    /** 设置场次编号。 */
    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    /** 读取所选座位编号列表。 */
    public List<String> getSeatIds() {
        return seatIds;
    }

    /** 设置所选座位编号列表。 */
    public void setSeatIds(List<String> seatIds) {
        this.seatIds = seatIds;
    }
}