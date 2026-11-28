package com.example.ticketcloud.web;

import com.example.ticketcloud.application.OrderCancellationService;
import com.example.ticketcloud.application.OrderPaymentResult;
import com.example.ticketcloud.application.OrderPaymentService;
import com.example.ticketcloud.application.OrderPlacementResult;
import com.example.ticketcloud.application.OrderPlacementService;
import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.UserQueryService;
import com.example.ticketcloud.web.dto.CreateOrderRequest;
import com.example.ticketcloud.web.dto.TicketOrderResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneOffset;

/** 处理手动下单、支付、取消和本人订单详情请求。 */
@RestController
public class TicketOrderController {
    private final OrderPlacementService orderPlacementService;
    private final UserQueryService userQueryService;
    private final TicketOrderService ticketOrderService;
    private final OrderCancellationService orderCancellationService;
    private final OrderPaymentService orderPaymentService;

    public TicketOrderController(
            OrderPlacementService orderPlacementService,
            UserQueryService userQueryService,
            TicketOrderService ticketOrderService,
            OrderCancellationService orderCancellationService,
            OrderPaymentService orderPaymentService) {
        this.orderPlacementService = orderPlacementService;
        this.userQueryService = userQueryService;
        this.ticketOrderService = ticketOrderService;
        this.orderCancellationService = orderCancellationService;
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

    private AppUser requireUser(Authentication authentication) {
        if (authentication == null) {
            throw new BusinessConflictException("请先登录", ErrorCode.AUTH_REQUIRED);
        }
        AppUser user = userQueryService.findByUsername(authentication.getName());
        if (user == null) {
            throw new BusinessConflictException("请先登录", ErrorCode.AUTH_REQUIRED);
        }
        return user;
    }

    private void requirePositiveId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("ID 必须为正整数");
        }
    }

    /** 校验下单请求并返回新订单或同一次购买的原订单。 */
    @PostMapping("/api/v1/orders")
    public ResponseEntity<TicketOrderResponse> placeManualOrder(
            Authentication authentication,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        AppUser user = requireUser(authentication);
        OrderPlacementResult result = orderPlacementService.placeManualOrder(
                user.getId(), request.getSessionId(), request.getSeatIds(), idempotencyKey);
        if (result == null) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        TicketOrderResponse response = toResponse(result.order());
        if (result.created()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        }
        return ResponseEntity.ok(response);
    }

    /** 按订单编号和用户编号查询本人订单。 */
    @GetMapping("/api/v1/orders/{id}")
    public ResponseEntity<TicketOrderResponse> findByIdAndUserId(
            @PathVariable("id") Long id, Authentication authentication) {
        requirePositiveId(id);
        AppUser user = requireUser(authentication);
        TicketOrder order = ticketOrderService.findByIdAndUserId(id, user.getId());
        if (order == null) {
            throw new ResourceNotFoundException(ErrorCode.ORDER_NOT_FOUND, "订单不存在");
        }
        return ResponseEntity.ok(toResponse(order));
    }

    @PostMapping("/api/v1/orders/{id}/cancel")
    public ResponseEntity<TicketOrderResponse> cancelOrder(
            @PathVariable("id") Long id, Authentication authentication) {
        requirePositiveId(id);
        AppUser user = requireUser(authentication);
        TicketOrder order = orderCancellationService.cancel(id, user.getId());
        if (order == null) {
            throw new ResourceNotFoundException(ErrorCode.ORDER_NOT_FOUND, "订单不存在");
        }
        return ResponseEntity.ok(toResponse(order));
    }

    @PostMapping("/api/v1/orders/{id}/mock-payment")
    public ResponseEntity<TicketOrderResponse> payOrder(
            @PathVariable("id") Long id, Authentication authentication) {
        requirePositiveId(id);
        AppUser user = requireUser(authentication);
        OrderPaymentResult result = orderPaymentService.pay(id, user.getId());
        if (result == null) {
            throw new ResourceNotFoundException(ErrorCode.ORDER_NOT_FOUND, "订单不存在");
        }
        if (result.expired()) {
            throw new BusinessConflictException("订单已过期", ErrorCode.ORDER_EXPIRED);
        }
        return ResponseEntity.ok(toResponse(result.order()));
    }
}
