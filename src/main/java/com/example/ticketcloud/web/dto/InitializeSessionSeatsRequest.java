package com.example.ticketcloud.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public class InitializeSessionSeatsRequest {
    @NotEmpty
    @Valid
    private List<@NotNull CreateSessionSeatRequest> seats;

    public List<CreateSessionSeatRequest> getSeats() {
        return seats;
    }

    public void setSeats(List<CreateSessionSeatRequest> seats) {
        this.seats = seats;
    }
// 生成 getter/setter
}