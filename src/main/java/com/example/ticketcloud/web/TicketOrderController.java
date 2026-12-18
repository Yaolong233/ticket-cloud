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
import com.example.ticketcloud.common.resilience.SentinelGuard;
import com.example.ticketcloud.common.resilience.SentinelRuleConfig;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.UserQueryService;
import com.example.ticketcloud.web.dto.CreateOrderRequest;
import com.example.ticketcloud.web.dto.OrderAcceptedResponse;
import com.example.ticketcloud.web.dto.PageResponse;
import com.example.ticketcloud.web.dto.TicketOrderResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 处理手动下单、支付、取消和本人订单详情请求。 */
@RestController
public class TicketOrderController {
    private final OrderPlacementService orderPlacementService;
    private final UserQueryService userQueryService;
    private final TicketOrderService ticketOrderService;
    private final OrderCancellationService orderCancellationService;
    private final OrderPaymentService orderPaymentService;
    private final SentinelGuard sentinelGuard;

    public TicketOrderController(
            OrderPlacementService orderPlacementService,
            UserQueryService userQueryService,
            TicketOrderService ticketOrderService,
            OrderCancellationService orderCancellationService,
            OrderPaymentService orderPaymentService,
            SentinelGuard sentinelGuard) {
        this.orderPlacementService = orderPlacementService;
        this.userQueryService = userQueryService;
        this.ticketOrderService = ticketOrderService;
        this.orderCancellationService = orderCancellationService;
        this.orderPaymentService = orderPaymentService;
        this.sentinelGuard = sentinelGuard;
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

    /** 校验下单请求（支持手动选座、自动连座以及热门场次异步排队 202 Accepted）。 */
    @PostMapping("/api/v1/orders")
    public ResponseEntity<?> placeOrder(
            Authentication authentication,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        AppUser user = requireUser(authentication);
        OrderPlacementResult result = sentinelGuard.execute(
                SentinelRuleConfig.RESOURCE_ORDER_PLACE,
                () -> orderPlacementService.placeOrder(user.getId(), request, idempotencyKey)
        );
        if (result == null) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        if (result.queued()) {
            List<String> seatIdStrings = result.seatIds() == null
                    ? List.of()
                    : result.seatIds().stream().map(String::valueOf).toList();
            OrderAcceptedResponse accepted = new OrderAcceptedResponse(
                    "QUEUED",
                    result.idempotencyKey(),
                    result.sessionId() == null ? null : result.sessionId().toString(),
                    seatIdStrings,
                    "已进入抢票排队，请通过幂等键轮询成单结果"
            );
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(accepted);
        }
        TicketOrderResponse response = toResponse(result.order());
        if (result.created()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        }
        return ResponseEntity.ok(response);
    }

    /** 按幂等键轮询异步排队订单结果：已落库返回 200 完整订单，仍在排队返回 202 QUEUED（TASK-28）。 */
    @GetMapping("/api/v1/orders/by-idempotency-key/{key}")
    public ResponseEntity<?> findByIdempotencyKey(
            @PathVariable("key") String key, Authentication authentication) {
        if (key == null || key.isBlank() || key.trim().length() > 64) {
            throw new IllegalArgumentException("Idempotency-Key 不合法");
        }
        AppUser user = requireUser(authentication);
        String trimmedKey = key.trim();
        String lookupKey = trimmedKey.startsWith("user:") ? trimmedKey : "user:" + trimmedKey;
        TicketOrder order = ticketOrderService.findByUserIdAndIdempotencyKey(user.getId(), lookupKey);
        if (order != null) {
            return ResponseEntity.ok(toResponse(order));
        }
        OrderAcceptedResponse pending = new OrderAcceptedResponse(
                "QUEUED",
                trimmedKey,
                null,
                List.of(),
                "订单正在异步创建中，请稍后重试查询"
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(pending);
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

    @GetMapping("/api/v1/orders")
    public ResponseEntity<PageResponse<TicketOrderResponse>> listMyOrders(@RequestParam(name = "page", defaultValue = "1") int page,
                                                                          @RequestParam(name = "size", defaultValue = "20") int size,
                                                                          Authentication authentication){
        if(page < 1 || size < 1 || size > 100){
            throw new IllegalArgumentException("分页参数不合法");
        }
        AppUser user = requireUser(authentication);
        int offset = (page - 1) * size;
        Long total = ticketOrderService.counterByUserId(user.getId());
        List<TicketOrder> orders =  ticketOrderService.findPageByUserId(user.getId() , offset , size);
        List<TicketOrderResponse> responses = new ArrayList<>();
        for(TicketOrder order : orders){
            TicketOrderResponse response = toResponse(order);
            responses.add(response);
        }
        return ResponseEntity.ok(new PageResponse<>(responses , page , size , total));
    }

    @GetMapping("/api/v1/admin/orders")
    public ResponseEntity<PageResponse<TicketOrderResponse>> listAdminOrders(@RequestParam(name = "page", defaultValue = "1") int page,
                                                                             @RequestParam(name = "size", defaultValue = "20") int size,
                                                                             @RequestParam(name = "sessionId", required = false) Long sessionId,
                                                                             @RequestParam(name = "status", required = false) String status){
        if(page < 1 || size < 1 || size > 100){
            throw new IllegalArgumentException("分页参数不合法");
        }
        if(sessionId != null){
            requirePositiveId(sessionId);
        }
        if (status != null && !Set.of("PENDING_PAYMENT", "PAID", "CANCELLED", "EXPIRED").contains(status)){
            throw new IllegalArgumentException("无效的订单状态");
        }
        // 第 ③ 步：计算偏移量，查总条数和当前页的数据
        int offset = (page - 1) * size;
        long total = ticketOrderService.countForAdmin(sessionId, status);
        List<TicketOrder> orders = ticketOrderService.findPageForAdmin(sessionId, status, offset, size);

// 第 ④ 步：逐条把数据库实体 TicketOrder 转成前端需要的 TicketOrderResponse
        List<TicketOrderResponse> responses = new ArrayList<>();
        for (TicketOrder order : orders) {
            TicketOrderResponse resp = toResponse(order);        // 先复用现成方法，把 id、状态、金额等通用字段都填好
            resp.setUserId(order.getUserId().toString());        // 管理端接口额外多填一个 userId（Long 转 String）
            responses.add(resp);                                 // 放进结果列表
        }

// 用 PageResponse 包装好（items, page, size, total），返回 200 OK
        return ResponseEntity.ok(new PageResponse<>(responses, page, size, total));
    }
}
