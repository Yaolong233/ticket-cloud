package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.inventory.cache.RedisInventoryPreDeductService;
import com.example.ticketcloud.messaging.AsyncOrderProducer;
import com.example.ticketcloud.messaging.model.AsyncOrderMessage;
import com.example.ticketcloud.web.dto.CreateOrderRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.Supplier;

/** 整理手动与自动连座下单请求，识别幂等重试并调用统一建单事务。 */
@Service
public class OrderPlacementService {

    private static final Logger log = LoggerFactory.getLogger(OrderPlacementService.class);
    private static final int MAX_AUTO_CONTENTION_ATTEMPTS = 5;

    private final OrderRequestNormalizer orderRequestNormalizer;
    private final TicketOrderService ticketOrderService;
    private final OrderCreationService orderCreationService;
    private final RedisInventoryPreDeductService redisInventoryPreDeductService;
    private final AsyncOrderProducer asyncOrderProducer;

    @Autowired
    public OrderPlacementService(
            OrderRequestNormalizer orderRequestNormalizer,
            TicketOrderService ticketOrderService,
            OrderCreationService orderCreationService,
            RedisInventoryPreDeductService redisInventoryPreDeductService,
            AsyncOrderProducer asyncOrderProducer) {
        this.orderRequestNormalizer = orderRequestNormalizer;
        this.ticketOrderService = ticketOrderService;
        this.orderCreationService = orderCreationService;
        this.redisInventoryPreDeductService = redisInventoryPreDeductService;
        this.asyncOrderProducer = asyncOrderProducer;
    }

    public OrderPlacementService(
            OrderRequestNormalizer orderRequestNormalizer,
            TicketOrderService ticketOrderService,
            OrderCreationService orderCreationService,
            RedisInventoryPreDeductService redisInventoryPreDeductService) {
        this(orderRequestNormalizer, ticketOrderService, orderCreationService, redisInventoryPreDeductService, null);
    }

    /** 统一入口：校验手动选座与自动连座二选一并分发下单。 */
    public OrderPlacementResult placeOrder(Long userId, CreateOrderRequest request, String idempotencyKey) {
        if (request == null) {
            throw new IllegalArgumentException("下单请求不能为空");
        }
        boolean hasManual = request.getSeatIds() != null;
        boolean hasAuto = request.getAutoSelect() != null;
        if (hasManual == hasAuto) {
            throw new IllegalArgumentException("seatIds 与 autoSelect 必须且只能提供一种");
        }
        if (hasManual) {
            return placeManualOrder(userId, request.getSessionId(), request.getSeatIds(), idempotencyKey);
        }
        CreateOrderRequest.AutoSelectRequest auto = request.getAutoSelect();
        return placeAutoOrder(userId, request.getSessionId(), auto.getZoneCode(), auto.getCount(), idempotencyKey);
    }

    /** 校验手动选座请求并返回新订单或同一次购买的原订单。 */
    public OrderPlacementResult placeManualOrder(
            Long userId, String sessionId, List<String> seatIds, String idempotencyKey) {
        Long normalizedSessionId = orderRequestNormalizer.normalizeSessionId(sessionId);
        List<Long> normalizedSeatIds = orderRequestNormalizer.normalizeSeatIds(seatIds);
        String normalizedKey = orderRequestNormalizer.normalizeIdempotencyKey(idempotencyKey);
        String requestHash = orderRequestNormalizer.createManualRequestHash(normalizedSessionId, normalizedSeatIds);

        return executeIdempotentOrder(
                userId,
                normalizedKey,
                requestHash,
                () -> {
                    RedisInventoryPreDeductService.PreDeductOutcome outcome =
                            redisInventoryPreDeductService.tryPreDeductManual(
                                    normalizedSessionId, userId, normalizedSeatIds);
                    if (outcome == RedisInventoryPreDeductService.PreDeductOutcome.DEDUCTED
                            && asyncOrderProducer != null
                            && asyncOrderProducer.isEnabled()) {
                        try {
                            asyncOrderProducer.sendAsyncOrder(new AsyncOrderMessage(
                                    1, userId, normalizedSessionId, normalizedSeatIds, normalizedKey, requestHash));
                            return OrderPlacementResult.queued(normalizedKey, normalizedSessionId, normalizedSeatIds);
                        } catch (RuntimeException mqEx) {
                            log.warn("异步建单 MQ 投递失败，平滑降级同步落库: sessionId={}, key={}, reason={}",
                                    normalizedSessionId, normalizedKey, mqEx.getMessage());
                        }
                    }
                    try {
                        OrderPlacementResult result = orderCreationService.createManualOrder(
                                userId, normalizedSessionId, normalizedSeatIds, normalizedKey, requestHash);
                        if (outcome == RedisInventoryPreDeductService.PreDeductOutcome.DEDUCTED
                                && (result == null || !result.created())) {
                            redisInventoryPreDeductService.rollbackPreDeduct(
                                    normalizedSessionId, userId, normalizedSeatIds);
                        }
                        return result;
                    } catch (RuntimeException ex) {
                        if (outcome == RedisInventoryPreDeductService.PreDeductOutcome.DEDUCTED) {
                            redisInventoryPreDeductService.rollbackPreDeduct(
                                    normalizedSessionId, userId, normalizedSeatIds);
                        }
                        throw ex;
                    }
                }
        );
    }

    /** 校验自动连座请求，在并发选座撞车时以新快照重试并返回订单。 */
    public OrderPlacementResult placeAutoOrder(
            Long userId, String sessionId, String zoneCode, Integer count, String idempotencyKey) {
        Long normalizedSessionId = orderRequestNormalizer.normalizeSessionId(sessionId);
        String normalizedZoneCode = orderRequestNormalizer.normalizeZoneCode(zoneCode);
        int normalizedCount = orderRequestNormalizer.normalizeAutoCount(count);
        String normalizedKey = orderRequestNormalizer.normalizeIdempotencyKey(idempotencyKey);
        String requestHash = orderRequestNormalizer.createAutoRequestHash(
                normalizedSessionId, normalizedZoneCode, normalizedCount);

        return executeIdempotentOrder(userId, normalizedKey, requestHash, () -> {
            for (int attempt = 1; attempt <= MAX_AUTO_CONTENTION_ATTEMPTS; attempt++) {
                try {
                    return orderCreationService.createAutoOrder(
                            userId, normalizedSessionId, normalizedZoneCode, normalizedCount, normalizedKey, requestHash);
                } catch (OrderCreationService.AutoSelectSeatContentionException ignored) {
                    if (attempt == MAX_AUTO_CONTENTION_ATTEMPTS) {
                        throw new BusinessConflictException("所选区域无足够连续座位", ErrorCode.SEAT_UNAVAILABLE);
                    }
                }
            }
            throw new BusinessConflictException("所选区域无足够连续座位", ErrorCode.SEAT_UNAVAILABLE);
        });
    }

    private OrderPlacementResult executeIdempotentOrder(
            Long userId,
            String normalizedKey,
            String requestHash,
            Supplier<OrderPlacementResult> creationAction) {
        TicketOrder existOrder = ticketOrderService.findByUserIdAndIdempotencyKey(userId, normalizedKey);
        if (existOrder != null) {
            if (!existOrder.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的购买内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new OrderPlacementResult(existOrder, false);
        }
        try {
            return creationAction.get();
        } catch (DuplicateKeyException exception) {
            TicketOrder order = ticketOrderService.findByUserIdAndIdempotencyKey(userId, normalizedKey);
            if (order == null) {
                throw exception;
            }
            if (!order.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的购买内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new OrderPlacementResult(order, false);
        }
    }
}
