package com.example.ticketcloud.application;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;

/** 整理手动下单请求，识别重试并调用创建事务。 */
@Service
public class OrderPlacementService {
    private final OrderRequestNormalizer orderRequestNormalizer;
    private final TicketOrderService ticketOrderService;
    private final ManualOrderCreationService manualOrderCreationService;

    /** 注入OrderPlacementService执行业务所需的依赖。 */
    public OrderPlacementService(
            OrderRequestNormalizer orderRequestNormalizer,
            TicketOrderService ticketOrderService,
            ManualOrderCreationService manualOrderCreationService) {
        this.orderRequestNormalizer = orderRequestNormalizer;
        this.ticketOrderService = ticketOrderService;
        this.manualOrderCreationService = manualOrderCreationService;
    }

    /** 校验下单请求并返回新订单或同一次购买的原订单。 */
    public OrderPlacementResult placeManualOrder(
            Long userId, String sessionId, List<String> seatsId, String idempotencyKey) {
        Long normalizedSessionId = orderRequestNormalizer.normalizeSessionId(sessionId);
        List<Long> normalizedSeatsIds = orderRequestNormalizer.normalizeSeatIds(seatsId);
        String normalizedKey = orderRequestNormalizer.normalizeIdempotencyKey(idempotencyKey);
        String requestHash = orderRequestNormalizer.createManualRequestHash(normalizedSessionId, normalizedSeatsIds);

        TicketOrder existOrder = ticketOrderService.findByUserIdAndIdempotencyKey(userId, normalizedKey);
        if (existOrder != null) {
            if (!existOrder.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的购买内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new OrderPlacementResult(existOrder, false);
        }
        try {
            return manualOrderCreationService.create(
                    userId,
                    normalizedSessionId,
                    normalizedSeatsIds,
                    normalizedKey,
                    requestHash
            );
        } catch (DuplicateKeyException exception) {
            TicketOrder order = ticketOrderService.findByUserIdAndIdempotencyKey(userId, normalizedKey);
            if (order == null) {
                throw exception;
            } else if (!order.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的购买内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new OrderPlacementResult(order, false);
        }
    }
}
