package com.example.ticketcloud.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 接收下单请求，支持手动选座（seatIds）与自动连座（autoSelect）二选一。 */
public class CreateOrderRequest {

    @NotBlank
    @Pattern(regexp = "[1-9][0-9]{0,18}")
    private String sessionId;

    @Size(min = 1, max = 4)
    private List<@NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}") String> seatIds;

    @Valid
    private AutoSelectRequest autoSelect;

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public List<String> getSeatIds() {
        return seatIds;
    }

    public void setSeatIds(List<String> seatIds) {
        this.seatIds = seatIds;
    }

    public AutoSelectRequest getAutoSelect() {
        return autoSelect;
    }

    public void setAutoSelect(AutoSelectRequest autoSelect) {
        this.autoSelect = autoSelect;
    }

    /** 自动连座请求参数。 */
    public static class AutoSelectRequest {
        private String zoneCode;
        private Integer count;

        public String getZoneCode() {
            return zoneCode;
        }

        public void setZoneCode(String zoneCode) {
            this.zoneCode = zoneCode;
        }

        public Integer getCount() {
            return count;
        }

        public void setCount(Integer count) {
            this.count = count;
        }
    }
}
