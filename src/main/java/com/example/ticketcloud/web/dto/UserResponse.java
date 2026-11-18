package com.example.ticketcloud.web.dto;

/** 返回客户端可见的用户信息。 */
public class UserResponse {
    private String id;
    private String username;
    private String role;

    /** 读取编号。 */
    public String getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(String id) {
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

    /** 读取用户角色。 */
    public String getRole() {
        return role;
    }

    /** 设置用户角色。 */
    public void setRole(String role) {
        this.role = role;
    }
}
