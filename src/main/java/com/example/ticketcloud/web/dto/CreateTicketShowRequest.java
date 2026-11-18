package com.example.ticketcloud.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 接收新建演出的名称、介绍和海报。 */
public class CreateTicketShowRequest {
    @NotBlank
    @Size(max = 200)
    private String title;

    private String description;

    @Size(max = 1024)
    private String posterUrl;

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
