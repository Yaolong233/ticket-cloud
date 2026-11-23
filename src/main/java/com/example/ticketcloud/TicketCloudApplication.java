package com.example.ticketcloud;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 启动票务后端并加载 Spring 组件。 */
@SpringBootApplication
@EnableScheduling
public class TicketCloudApplication {

    /** 启动 Spring Boot 票务应用。 */
    public static void main(String[] args) {
        SpringApplication.run(TicketCloudApplication.class, args);
    }

}
