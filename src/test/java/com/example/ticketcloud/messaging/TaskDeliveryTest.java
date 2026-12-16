package com.example.ticketcloud.messaging;

import com.example.ticketcloud.application.OrderExpiryService;
import com.example.ticketcloud.application.WaitlistScanJob;
import com.example.ticketcloud.messaging.model.OutboxEvent;
import org.apache.rocketmq.client.apis.message.Message;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * TASK-23 & TASK-24 单元测试：
 * 验证 RocketMQ 5.x 绝对定时时间戳构造、订单过期/候补唤醒幂等消费、毒丸消息忽略与异常重试语义。
 */
@ExtendWith(MockitoExtension.class)
class TaskDeliveryTest {

    @Mock
    private OrderExpiryService orderExpiryService;

    @Mock
    private WaitlistScanJob waitlistScanJob;

    private ObjectMapper objectMapper;
    private RocketMqOutboxDispatcher dispatcher;
    private OrderExpiryConsumer orderExpiryConsumer;
    private WaitlistWakeupConsumer waitlistWakeupConsumer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        dispatcher = new RocketMqOutboxDispatcher(
                objectMapper,
                "localhost:8081",
                "ticket-order-expiry-v1",
                "ticket-waitlist-v1");
        orderExpiryConsumer = new OrderExpiryConsumer(
                orderExpiryService,
                objectMapper,
                false,
                "localhost:8081",
                "ticket-order-expiry-v1",
                "ticket-order-expiry-cg");
        waitlistWakeupConsumer = new WaitlistWakeupConsumer(
                waitlistScanJob,
                objectMapper,
                false,
                "localhost:8081",
                "ticket-waitlist-v1",
                "ticket-waitlist-wakeup-cg");
    }

    @Test
    void buildMessageSetsAbsoluteDeliveryTimestampForFutureOrderExpiry() {
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        Instant expiresAt = Instant.parse("2026-12-16T10:15:00Z");

        OutboxEvent event = new OutboxEvent();
        event.setEventId("evt-order-42");
        event.setEventType(OutboxEvent.TYPE_ORDER_EXPIRY_DUE);
        event.setPayload("{\"schemaVersion\":1,\"orderId\":\"42\",\"expiresAt\":\"2026-12-16T10:15:00Z\"}");

        Message message = dispatcher.buildMessage(event, now);

        assertEquals("ticket-order-expiry-v1", message.getTopic());
        assertEquals(OutboxEvent.TYPE_ORDER_EXPIRY_DUE, message.getTag().orElse(null));
        assertTrue(message.getKeys().contains("evt-order-42"));
        assertTrue(message.getDeliveryTimestamp().isPresent());
        assertEquals(expiresAt.toEpochMilli(), message.getDeliveryTimestamp().get());
    }

    @Test
    void buildMessageSendsImmediatelyWhenOrderExpiryAlreadyPassed() {
        Instant now = Instant.parse("2026-12-16T10:20:00Z");

        OutboxEvent event = new OutboxEvent();
        event.setEventId("evt-order-43");
        event.setEventType(OutboxEvent.TYPE_ORDER_EXPIRY_DUE);
        event.setPayload("{\"schemaVersion\":1,\"orderId\":\"43\",\"expiresAt\":\"2026-12-16T10:15:00Z\"}");

        Message message = dispatcher.buildMessage(event, now);

        assertEquals("ticket-order-expiry-v1", message.getTopic());
        assertFalse(message.getDeliveryTimestamp().isPresent());
    }

    @Test
    void buildMessageRoutesWaitlistWakeupToWaitlistTopicImmediately() {
        Instant now = Instant.parse("2026-12-16T10:00:00Z");

        OutboxEvent event = new OutboxEvent();
        event.setEventId("evt-wl-7");
        event.setEventType(OutboxEvent.TYPE_WAITLIST_WAKEUP);
        event.setPayload("{\"schemaVersion\":1,\"sessionId\":\"7\",\"reason\":\"ORDER_CANCELLED\"}");

        Message message = dispatcher.buildMessage(event, now);

        assertEquals("ticket-waitlist-v1", message.getTopic());
        assertEquals(OutboxEvent.TYPE_WAITLIST_WAKEUP, message.getTag().orElse(null));
        assertTrue(message.getKeys().contains("evt-wl-7"));
        assertFalse(message.getDeliveryTimestamp().isPresent());
    }

    @Test
    void orderExpiryConsumerHandlesValidAndDuplicateDeliveriesIdempotently() {
        String payload = "{\"schemaVersion\":1,\"orderId\":\"42\",\"expiresAt\":\"2026-12-16T10:15:00Z\"}";

        assertTrue(orderExpiryConsumer.handleExpiryPayload(payload));
        assertTrue(orderExpiryConsumer.handleExpiryPayload(payload));

        verify(orderExpiryService, times(2)).expireSingleOrder(42L);
    }

    @Test
    void orderExpiryConsumerAcksPoisonPillPayloadsWithoutCallingService() {
        assertTrue(orderExpiryConsumer.handleExpiryPayload("{\"schemaVersion\":2,\"orderId\":\"42\"}"));
        assertTrue(orderExpiryConsumer.handleExpiryPayload("{\"schemaVersion\":1,\"orderId\":\"invalid\"}"));
        assertTrue(orderExpiryConsumer.handleExpiryPayload("{not-json"));

        verifyNoInteractions(orderExpiryService);
    }

    @Test
    void orderExpiryConsumerReturnsFalseOnDownstreamFailureToTriggerRetry() {
        doThrow(new RuntimeException("db timeout")).when(orderExpiryService).expireSingleOrder(99L);

        boolean ack = orderExpiryConsumer.handleExpiryPayload("{\"schemaVersion\":1,\"orderId\":\"99\"}");

        assertFalse(ack);
        verify(orderExpiryService).expireSingleOrder(99L);
    }

    @Test
    void waitlistWakeupConsumerWakesSessionAndRetriesOnFailure() {
        assertTrue(waitlistWakeupConsumer.handleWakeupPayload("{\"schemaVersion\":1,\"sessionId\":\"7\"}"));
        verify(waitlistScanJob).matchSessionWaitlists(7L);

        doThrow(new RuntimeException("temporary lock error")).when(waitlistScanJob).matchSessionWaitlists(8L);
        assertFalse(waitlistWakeupConsumer.handleWakeupPayload("{\"schemaVersion\":1,\"sessionId\":\"8\"}"));
        verify(waitlistScanJob).matchSessionWaitlists(8L);
    }

    @Test
    void waitlistWakeupConsumerAcksPoisonPillWithoutCallingScanJob() {
        assertTrue(waitlistWakeupConsumer.handleWakeupPayload("{\"schemaVersion\":99,\"sessionId\":\"7\"}"));
        assertTrue(waitlistWakeupConsumer.handleWakeupPayload("{\"schemaVersion\":1,\"sessionId\":\"0\"}"));

        verifyNoInteractions(waitlistScanJob);
    }
}
