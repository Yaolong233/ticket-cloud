package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public class CreateOrderRequest {

    @NotBlank
    @Pattern(regexp = "[1-9][0-9]{0,18}")
    private String sessionId;

    @NotNull
    @Size(min = 1, max = 4)
    private List<@NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}") String> seatIds;

    // 生成 getter 和 setter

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
}