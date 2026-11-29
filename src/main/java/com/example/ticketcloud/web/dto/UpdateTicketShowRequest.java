package com.example.ticketcloud.web.dto;

public class UpdateTicketShowRequest {
    private String title;
    private String description;
    private String posterUrl;
    private boolean titlePresent;
    private boolean descriptionPresent;
    private boolean PosterUrlPresent;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
        this.titlePresent = true;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
        this.descriptionPresent = true;
    }

    public String getPosterUrl() {
        return posterUrl;
    }

    public void setPosterUrl(String posterUrl) {
        this.posterUrl = posterUrl;
        this.PosterUrlPresent = true;
    }

    public boolean isTitlePresent() {
        return titlePresent;
    }

    public void setTitlePresent(boolean titlePresent) {
        this.titlePresent = titlePresent;
    }

    public boolean isDescriptionPresent() {
        return descriptionPresent;
    }

    public void setDescriptionPresent(boolean descriptionPresent) {
        this.descriptionPresent = descriptionPresent;
    }

    public boolean isPosterUrlPresent() {
        return PosterUrlPresent;
    }

    public void setPosterUrlPresent(boolean posterUrlPresent) {
        PosterUrlPresent = posterUrlPresent;
    }

}
