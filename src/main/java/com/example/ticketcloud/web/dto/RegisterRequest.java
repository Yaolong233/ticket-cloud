package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/** 接收注册用户名和密码。 */
public class RegisterRequest {
    @NotBlank
    @Pattern(regexp = "[A-Za-z0-9_]{3,50}")
    private String username;
    @NotBlank
    @Size(min = 8, max = 64)
    private String password;

    /** 读取用户名。 */
    public String getUsername() {
        return username;
    }

    /** 设置用户名。 */
    public void setUsername(String username) {
        this.username = username;
    }

    /** 读取注册密码。 */
    public String getPassword() {
        return password;
    }

    /** 设置注册密码。 */
    public void setPassword(String password) {
        this.password = password;
    }
}
