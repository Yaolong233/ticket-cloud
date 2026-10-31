package com.example.ticketcloud;

import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
public class HelloController {
    @PostMapping("/debug/request")
    public Map<String, Object> inspectRequest(
            @RequestHeader("X-Request-Id") String requestId,
            @RequestHeader(value = "Authorization", required = false)
            String authorization,
            @RequestBody Map<String, Object> body) {

        return Map.of(
                "requestId", requestId,
                "authorizationPresent", authorization != null,
                "receivedBody", body
        );
    }
    @GetMapping("/api/shows/demo")
    public String showDemo() {
        return "星河音乐会·周末专场（周六场）";
    }
    @GetMapping("/hello")
    public String hello() {
        String projectName = "Ticket Cloud";
        int completedLessons = 1;
        String message = projectName + "，已完成 "
                + completedLessons + " 节练习";
        return message;
    }
    @GetMapping("/debug/price")
    public String calculatePrice() {
        int unitPrice = 100;
        int quantity = 3;
        int discountPercent = 90;

        int originalAmount = unitPrice * quantity;
        double finalAmount = calculateDiscount(originalAmount, discountPercent);

        return "折后总价：" + finalAmount;
    }

    private double calculateDiscount(int amount, int percent) {
        double rate = percent / 100.0;
        double result = amount * rate;
        if (result >= 300)result -= 30;
        return result;
    }

}