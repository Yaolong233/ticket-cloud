package com.example.ticketcloud.identity.model;

import java.time.LocalDateTime;

/** 保存一条用户账号记录的数据。 */
public class AppUser {
    private Long id;
    private String username;
    private String passwordHash;
    private String role;
    private Boolean enabled;
    private LocalDateTime createdAt;

    /** 读取编号。 */
    public Long getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 读取用户名。 */
    public String getUsername() {
        return username;
    }

    /** 设置用户名。 */
    public void setUsername(String username) {
        this.username = username;
    }

    /** 读取密码哈希。 */
    public String getPasswordHash() {
        return passwordHash;
    }

    /** 设置密码哈希。 */
    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    /** 读取用户角色。 */
    public String getRole() {
        return role;
    }

    /** 设置用户角色。 */
    public void setRole(String role) {
        this.role = role;
    }

    /** 读取账号启用标记。 */
    public Boolean getEnabled() {
        return enabled;
    }

    /** 设置账号启用标记。 */
    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    /** 读取创建时间。 */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
