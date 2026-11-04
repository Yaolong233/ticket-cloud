package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

public class RegisterRequest {
    @NotBlank
    @Pattern(regexp = "[A-Za-z0-9_]{3,50}")
    private String username;
    @NotBlank
    @Size(min = 8, max = 64)
    private String password;

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
