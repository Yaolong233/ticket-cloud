package com.example.ticketcloud.web.dto;

import java.time.Instant;

/** 返回客户端可见的演出项目信息。 */
public class TicketShowResponse {
    private String id;
    private String title;
    private String description;
    private String posterUrl;

    /** 读取编号。 */
    public String getId() {
        return id;
    }

    /** 设置编号。 */
    public void setId(String id) {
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
}
