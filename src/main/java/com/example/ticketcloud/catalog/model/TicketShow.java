package com.example.ticketcloud.catalog.model;

import java.time.LocalDateTime;

/** 保存一条演出项目记录的数据。 */
public class TicketShow {
    private Long id;
    private String title;
    private String description;
    private String posterUrl;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;


    /** 读取编号。 */
    public Long getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 读取演出名称。 */
    public String getTitle() {
        return title;
    }

    /** 设置演出名称。 */
    public void setTitle(String title) {
        this.title = title;
    }

    /** 读取演出介绍。 */
    public String getDescription() {
        return description;
    }

    /** 设置演出介绍。 */
    public void setDescription(String description) {
        this.description = description;
    }

    /** 读取演出海报地址。 */
    public String getPosterUrl() {
        return posterUrl;
    }

    /** 设置演出海报地址。 */
    public void setPosterUrl(String posterUrl) {
        this.posterUrl = posterUrl;
    }

    /** 读取创建时间。 */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 读取最后更新时间。 */
    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** 设置最后更新时间。 */
    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
