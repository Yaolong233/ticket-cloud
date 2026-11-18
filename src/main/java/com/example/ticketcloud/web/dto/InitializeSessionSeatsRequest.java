package com.example.ticketcloud.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** 接收要为指定场次初始化的座位列表。 */
public class InitializeSessionSeatsRequest {
    @NotEmpty
    @Valid
    private List<@NotNull CreateSessionSeatRequest> seats;

    /** 读取待初始化的座位列表。 */
    public List<CreateSessionSeatRequest> getSeats() {
        return seats;
    }

    /** 设置待初始化的座位列表。 */
    public void setSeats(List<CreateSessionSeatRequest> seats) {
        this.seats = seats;
    }
// 生成 getter/setter
}