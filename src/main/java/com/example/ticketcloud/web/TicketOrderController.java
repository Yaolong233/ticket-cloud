package com.example.ticketcloud.web;

import com.example.ticketcloud.application.*;
import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.UserQueryService;
import com.example.ticketcloud.web.dto.CreateOrderRequest;
import com.example.ticketcloud.web.dto.TicketOrderResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.ZoneOffset;

/** 处理手动下单和本人订单详情请求。 */
@RestController
public class TicketOrderController {
    private final OrderPlacementService orderPlacementService;
    private final UserQueryService userQueryService;
    private final TicketOrderService ticketOrderService;
    private final OrderCancellationService orderCancellationService;
    private final OrderClosingService orderClosingService;
    private final OrderPaymentService orderPaymentService;

    public TicketOrderController(OrderPlacementService orderPlacementService, UserQueryService userQueryService, TicketOrderService ticketOrderService, OrderCancellationService orderCancellationService, OrderClosingService orderClosingService, OrderPaymentService orderPaymentService) {
        this.orderPlacementService = orderPlacementService;
        this.userQueryService = userQueryService;
        this.ticketOrderService = ticketOrderService;
        this.orderCancellationService = orderCancellationService;
        this.orderClosingService = orderClosingService;
        this.orderPaymentService = orderPaymentService;
    }

    /** 将订单转换为客户端使用的响应格式。 */
    private TicketOrderResponse toResponse(TicketOrder order) {
        TicketOrderResponse response = new TicketOrderResponse();
        response.setId(order.getId().toString());
        response.setSessionId(order.getSessionId().toString());
        response.setTotalAmount(order.getTotalAmount().toPlainString());
        response.setExpireTime(order.getExpireTime().toInstant(ZoneOffset.UTC));
        response.setSessionStartTime(order.getSessionStartTime().toInstant(ZoneOffset.UTC));
        response.setSeatCount(order.getSeatCount());
        response.setStatus(order.getStatus());
        response.setShowTitle(order.getShowTitle());
        response.setVenueName(order.getVenueName());
        return response;
    }
    /** 校验下单请求并返回新订单或同一次购买的原订单。 */
    @PostMapping("/api/v1/orders")
    public ResponseEntity<TicketOrderResponse> placeManualOrder(
            Authentication authentication,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request){
        AppUser user = userQueryService.findByUsername(authentication.getName());
        if(user == null){
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        OrderPlacementResult result;
        try{
            result = orderPlacementService.placeManualOrder(user.getId() , request.getSessionId() , request.getSeatIds() , idempotencyKey);

        }catch (BusinessConflictException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, exception.getMessage(), exception);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
        if(result == null){
            return ResponseEntity.notFound().build();
        }
        TicketOrder order = result.order();
        TicketOrderResponse response = toResponse(order);
        if (result.created()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        }
        return ResponseEntity.ok(response);
    }
    /** 按订单编号和用户编号查询本人订单。 */
    @GetMapping("/api/v1/orders/{id}")
    public ResponseEntity<TicketOrderResponse> findByIdAndUserId(@PathVariable("id") Long id , Authentication authentication){
        AppUser user = userQueryService.findByUsername(authentication.getName());
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        TicketOrder order = ticketOrderService.findByIdAndUserId(id, user.getId());
        if(order == null){
            return ResponseEntity.notFound().build();
        }
        TicketOrderResponse response = toResponse(order);

        return ResponseEntity.ok(response);
    }
    @PostMapping("/api/v1/orders/{id}/cancel")
    public ResponseEntity<TicketOrderResponse> cancelOrder(@PathVariable("id") Long id , Authentication authentication){
        AppUser user = userQueryService.findByUsername(authentication.getName());
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        TicketOrder order ;
        try {
            order = orderCancellationService.cancel(id, user.getId());
        } catch (BusinessConflictException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, exception.getMessage(), exception);
        }

        if (order == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(toResponse(order));
    }
    @PostMapping("/api/v1/orders/{id}/mock-payment")
    public ResponseEntity<TicketOrderResponse> payOrder(@PathVariable("id") Long id , Authentication authentication){
        AppUser user = userQueryService.findByUsername(authentication.getName());
        if(user == null){
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        OrderPaymentResult result;
        try{
            result =  orderPaymentService.pay(id , user.getId());
            if(result == null){
                return ResponseEntity.notFound().build();
            }
        }catch (BusinessConflictException exception){
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, exception.getMessage(), exception);
        }
        if (result.expired()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "订单已过期");
        }
        return ResponseEntity.ok(toResponse(result.order()));
    }

}
