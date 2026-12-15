package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 接收候补申请请求（API-24）。 */
public class CreateWaitlistRequest {

    @NotBlank
    @Pattern(regexp = "[1-9][0-9]{0,18}")
    private String sessionId;

    @NotBlank
    @Size(max = 32)
    private String zoneCode;

    @NotNull
    @Min(1)
    @Max(2)
    private Integer needCount;

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getZoneCode() {
        return zoneCode;
    }

    public void setZoneCode(String zoneCode) {
        this.zoneCode = zoneCode;
    }

    public Integer getNeedCount() {
        return needCount;
    }

    public void setNeedCount(Integer needCount) {
        this.needCount = needCount;
    }
}
