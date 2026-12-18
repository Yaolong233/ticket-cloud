package com.example.ticketcloud.messaging;

import com.example.ticketcloud.application.OrderCreationService;
import com.example.ticketcloud.application.OrderPlacementResult;
import com.example.ticketcloud.application.OrderPlacementService;
import com.example.ticketcloud.application.OrderRequestNormalizer;
import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.booking.service.TicketOrderService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.inventory.cache.RedisInventoryPreDeductService;
import com.example.ticketcloud.messaging.model.AsyncOrderMessage;
import org.apache.rocketmq.client.apis.message.Message;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * TASK-28 测试：
 * 验证热门场次 Lua 预扣通过后进入 MQ 异步建单（202 QUEUED）、
 * 消费者受控落库与幂等重复投递、业务失败自动回滚 Redis 预扣库存以及 MQ 故障平滑降级同步落库。
 */
@ExtendWith(MockitoExtension.class)
class AsyncOrderQueueIT {

    @Mock
    private TicketOrderService ticketOrderService;

    @Mock
    private OrderCreationService orderCreationService;

    @Mock
    private RedisInventoryPreDeductService redisInventoryPreDeductService;

    @Mock
    private AsyncOrderProducer mockAsyncOrderProducer;

    private ObjectMapper objectMapper;
    private OrderPlacementService orderPlacementService;
    private AsyncOrderConsumer asyncOrderConsumer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        orderPlacementService = new OrderPlacementService(
                new OrderRequestNormalizer(),
                ticketOrderService,
                orderCreationService,
                redisInventoryPreDeductService,
                mockAsyncOrderProducer);
        asyncOrderConsumer = new AsyncOrderConsumer(
                orderCreationService,
                redisInventoryPreDeductService,
                objectMapper,
                false,
                false,
                "localhost:8081",
                "ticket-async-order-v1",
                "ticket-async-order-cg",
                8);
    }

    @Test
    void manualOrderReturnsQueuedWhenPreDeductedAndAsyncQueueEnabled() {
        String key = "11111111-1111-4111-8111-111111111111";
        String normalizedKey = "user:" + key;
        when(ticketOrderService.findByUserIdAndIdempotencyKey(7L, normalizedKey)).thenReturn(null);
        when(redisInventoryPreDeductService.tryPreDeductManual(10L, 7L, List.of(101L, 102L)))
                .thenReturn(RedisInventoryPreDeductService.PreDeductOutcome.DEDUCTED);
        when(mockAsyncOrderProducer.isEnabled()).thenReturn(true);

        OrderPlacementResult result = orderPlacementService.placeManualOrder(
                7L, "10", List.of("102", "101"), key);

        assertTrue(result.queued());
        assertEquals(normalizedKey, result.idempotencyKey());
        assertEquals(10L, result.sessionId());
        assertEquals(List.of(101L, 102L), result.seatIds());

        ArgumentCaptor<AsyncOrderMessage> captor = ArgumentCaptor.forClass(AsyncOrderMessage.class);
        verify(mockAsyncOrderProducer).sendAsyncOrder(captor.capture());
        assertEquals(1, captor.getValue().schemaVersion());
        assertEquals(7L, captor.getValue().userId());
        assertEquals(10L, captor.getValue().sessionId());
        assertEquals(List.of(101L, 102L), captor.getValue().seatIds());
        verifyNoInteractions(orderCreationService);
    }

    @Test
    void manualOrderFallsBackToSyncCreationWhenMqSendFails() {
        String key = "22222222-2222-4222-8222-222222222222";
        String normalizedKey = "user:" + key;
        TicketOrder createdOrder = new TicketOrder();
        createdOrder.setId(500L);

        when(ticketOrderService.findByUserIdAndIdempotencyKey(7L, normalizedKey)).thenReturn(null);
        when(redisInventoryPreDeductService.tryPreDeductManual(10L, 7L, List.of(101L)))
                .thenReturn(RedisInventoryPreDeductService.PreDeductOutcome.DEDUCTED);
        when(mockAsyncOrderProducer.isEnabled()).thenReturn(true);
        doThrow(new IllegalStateException("broker unavailable"))
                .when(mockAsyncOrderProducer).sendAsyncOrder(any(AsyncOrderMessage.class));
        when(orderCreationService.createManualOrder(eq(7L), eq(10L), eq(List.of(101L)), eq(normalizedKey), any()))
                .thenReturn(new OrderPlacementResult(createdOrder, true));

        OrderPlacementResult result = orderPlacementService.placeManualOrder(
                7L, "10", List.of("101"), key);

        assertFalse(result.queued());
        assertTrue(result.created());
        assertEquals(500L, result.order().getId());
        verify(redisInventoryPreDeductService, never()).rollbackPreDeduct(any(), any(), any());
    }

    @Test
    void producerBuildsRocketMqMessageWithTopicTagAndIdempotencyKey() {
        AsyncOrderProducer realProducer = new AsyncOrderProducer(
                objectMapper, true, "localhost:8081", "ticket-async-order-v1");
        AsyncOrderMessage msg = new AsyncOrderMessage(
                1, 7L, 10L, List.of(101L, 102L), "idem-msg-1", "hash-abc");

        Message built = realProducer.buildMessage(msg);

        assertEquals("ticket-async-order-v1", built.getTopic());
        assertEquals(AsyncOrderProducer.TAG_ASYNC_ORDER_CREATE, built.getTag().orElse(null));
        assertTrue(built.getKeys().contains("idem-msg-1"));
    }

    @Test
    void consumerPersistsOrderAndHandlesDuplicateDeliveryIdempotently() {
        TicketOrder order = new TicketOrder();
        order.setId(888L);
        String payload = objectMapper.writeValueAsString(
                new AsyncOrderMessage(1, 7L, 10L, List.of(101L), "idem-c-1", "hash-1"));

        // 首次正常落库
        when(orderCreationService.createManualOrder(7L, 10L, List.of(101L), "idem-c-1", "hash-1"))
                .thenReturn(new OrderPlacementResult(order, true));
        assertTrue(asyncOrderConsumer.handleOrderPayload(payload));

        // 重复投递命中唯一键冲突，幂等 ACK 且绝不回滚已成单库存
        when(orderCreationService.createManualOrder(7L, 10L, List.of(101L), "idem-c-1", "hash-1"))
                .thenThrow(new DuplicateKeyException("uk_user_idempotency"));
        assertTrue(asyncOrderConsumer.handleOrderPayload(payload));

        verify(redisInventoryPreDeductService, never()).rollbackPreDeduct(any(), any(), any());
    }

    @Test
    void consumerRollsBackRedisPreDeductOnTerminalBusinessConflict() {
        String payload = objectMapper.writeValueAsString(
                new AsyncOrderMessage(1, 7L, 10L, List.of(101L, 102L), "idem-c-2", "hash-2"));

        when(orderCreationService.createManualOrder(7L, 10L, List.of(101L, 102L), "idem-c-2", "hash-2"))
                .thenThrow(new BusinessConflictException("超过限购", ErrorCode.QUOTA_EXCEEDED));

        boolean ack = asyncOrderConsumer.handleOrderPayload(payload);

        assertTrue(ack);
        verify(redisInventoryPreDeductService).rollbackPreDeduct(10L, 7L, List.of(101L, 102L));
    }

    @Test
    void consumerReturnsFalseForRetryOnTransientDbExceptionWithoutRollback() {
        String payload = objectMapper.writeValueAsString(
                new AsyncOrderMessage(1, 7L, 10L, List.of(101L), "idem-c-3", "hash-3"));

        when(orderCreationService.createManualOrder(7L, 10L, List.of(101L), "idem-c-3", "hash-3"))
                .thenThrow(new RuntimeException("mysql connection reset"));

        boolean ack = asyncOrderConsumer.handleOrderPayload(payload);

        assertFalse(ack);
        verify(redisInventoryPreDeductService, never()).rollbackPreDeduct(any(), any(), any());
    }

    @Test
    void consumerAcksMalformedPoisonPillWithoutTouchingServices() {
        assertTrue(asyncOrderConsumer.handleOrderPayload("{bad-json"));
        assertTrue(asyncOrderConsumer.handleOrderPayload("{\"schemaVersion\":2,\"userId\":7}"));

        verifyNoInteractions(orderCreationService);
        verifyNoInteractions(redisInventoryPreDeductService);
    }
}
