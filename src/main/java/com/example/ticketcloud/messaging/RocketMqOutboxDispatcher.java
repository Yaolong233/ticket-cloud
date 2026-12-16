package com.example.ticketcloud.messaging;

import com.example.ticketcloud.messaging.model.OutboxEvent;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.message.Message;
import org.apache.rocketmq.client.apis.message.MessageBuilder;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.apache.rocketmq.client.apis.producer.SendReceipt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

/**
 * RocketMQ 5.x Outbox 投递器（TASK-23）：
 * 支持将 ORDER_EXPIRY_DUE 按原绝对到期时间戳（毫秒级定时消息）投递至 Broker，
 * 并由 Canal CDC 中继器或补偿发布器在事务外调用。
 */
@Component
@Primary
@ConditionalOnProperty(name = "ticket.messaging.rocketmq.enabled", havingValue = "true")
public class RocketMqOutboxDispatcher implements OutboxMessageDispatcher {

    private static final Logger log = LoggerFactory.getLogger(RocketMqOutboxDispatcher.class);

    private final ObjectMapper objectMapper;
    private final String endpoints;
    private final String orderExpiryTopic;
    private final String waitlistWakeupTopic;

    private volatile Producer producer;

    public RocketMqOutboxDispatcher(
            ObjectMapper objectMapper,
            @Value("${ticket.messaging.rocketmq.endpoints:localhost:8081}") String endpoints,
            @Value("${ticket.messaging.rocketmq.topic.order-expiry:ticket-order-expiry-v1}") String orderExpiryTopic,
            @Value("${ticket.messaging.rocketmq.topic.waitlist-wakeup:ticket-waitlist-v1}") String waitlistWakeupTopic) {
        this.objectMapper = objectMapper;
        this.endpoints = endpoints;
        this.orderExpiryTopic = orderExpiryTopic;
        this.waitlistWakeupTopic = waitlistWakeupTopic;
    }

    @Override
    public void dispatch(OutboxEvent event) {
        try {
            Producer activeProducer = getOrCreateProducer();
            Message message = buildMessage(event, Instant.now());
            SendReceipt receipt = activeProducer.send(message);
            log.info("RocketMQ 投递成功: eventId={}, eventType={}, messageId={}",
                    event.getEventId(), event.getEventType(), receipt.getMessageId());
        } catch (Exception ex) {
            throw new IllegalStateException("RocketMQ 投递失败: " + ex.getMessage(), ex);
        }
    }

    /** 构造 RocketMQ 5.x 消息：ORDER_EXPIRY_DUE 未到期时写入绝对定时投递时间戳，已到期则即时投递。 */
    Message buildMessage(OutboxEvent event, Instant now) {
        ClientServiceProvider provider = ClientServiceProvider.loadService();
        String topic;
        String tag;
        if (OutboxEvent.TYPE_ORDER_EXPIRY_DUE.equals(event.getEventType())) {
            topic = orderExpiryTopic;
            tag = OutboxEvent.TYPE_ORDER_EXPIRY_DUE;
        } else if (OutboxEvent.TYPE_WAITLIST_WAKEUP.equals(event.getEventType())) {
            topic = waitlistWakeupTopic;
            tag = OutboxEvent.TYPE_WAITLIST_WAKEUP;
        } else {
            throw new IllegalArgumentException("不支持的 Outbox 事件类型: " + event.getEventType());
        }

        MessageBuilder builder = provider.newMessageBuilder()
                .setTopic(topic)
                .setTag(tag)
                .setKeys(event.getEventId())
                .setBody(event.getPayload().getBytes(StandardCharsets.UTF_8));

        if (OutboxEvent.TYPE_ORDER_EXPIRY_DUE.equals(event.getEventType())) {
            Instant expiresAt = extractExpiresAt(event.getPayload());
            if (expiresAt != null && expiresAt.isAfter(now)) {
                builder.setDeliveryTimestamp(expiresAt.toEpochMilli());
            }
        }
        return builder.build();
    }

    private Instant extractExpiresAt(String payloadJson) {
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            JsonNode node = root.get("expiresAt");
            if (node == null || node.isNull() || node.asText().isBlank()) {
                return null;
            }
            return Instant.parse(node.asText());
        } catch (Exception ex) {
            return null;
        }
    }

    private Producer getOrCreateProducer() throws ClientException {
        Producer current = this.producer;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (this.producer == null) {
                ClientServiceProvider provider = ClientServiceProvider.loadService();
                ClientConfiguration config = ClientConfiguration.newBuilder()
                        .setEndpoints(endpoints)
                        .setRequestTimeout(Duration.ofSeconds(3))
                        .build();
                this.producer = provider.newProducerBuilder()
                        .setClientConfiguration(config)
                        .setTopics(orderExpiryTopic, waitlistWakeupTopic)
                        .build();
            }
            return this.producer;
        }
    }

    @PreDestroy
    public void shutdown() {
        Producer current = this.producer;
        if (current != null) {
            try {
                current.close();
            } catch (Exception ex) {
                log.warn("关闭 RocketMQ Producer 失败: reason={}", ex.getMessage());
            }
        }
    }
}
