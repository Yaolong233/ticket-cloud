package com.example.ticketcloud;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloController {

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
        int unitPrice = 199;
        int quantity = 2;
        int discountPercent = 90;

        int originalAmount = unitPrice * quantity;
        int finalAmount = originalAmount * (discountPercent / 100);

        return "折后总价：" + finalAmount;
    }
}