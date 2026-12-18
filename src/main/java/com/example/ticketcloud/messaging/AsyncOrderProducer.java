package com.example.ticketcloud.messaging;

import com.example.ticketcloud.messaging.model.AsyncOrderMessage;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.message.Message;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.apache.rocketmq.client.apis.producer.SendReceipt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 热门场次异步建单生产者（TASK-28）：
 * 在 Redis + Lua 原子预扣成功后，将建单请求投递至 RocketMQ 队列削峰，
 * 由消费者按 MySQL 可承受的恒定并发平稳落库。
 */
@Component
public class AsyncOrderProducer {

    private static final Logger log = LoggerFactory.getLogger(AsyncOrderProducer.class);
    public static final String TAG_ASYNC_ORDER_CREATE = "ASYNC_ORDER_CREATE";

    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final String endpoints;
    private final String topic;

    private volatile Producer producer;

    public AsyncOrderProducer(
            ObjectMapper objectMapper,
            @Value("${ticket.order.async-queue.enabled:false}") boolean enabled,
            @Value("${ticket.messaging.rocketmq.endpoints:localhost:8081}") String endpoints,
            @Value("${ticket.messaging.rocketmq.topic.async-order:ticket-async-order-v1}") String topic) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.endpoints = endpoints;
        this.topic = topic;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void sendAsyncOrder(AsyncOrderMessage orderMessage) {
        try {
            Producer activeProducer = getOrCreateProducer();
            Message message = buildMessage(orderMessage);
            SendReceipt receipt = activeProducer.send(message);
            log.info("异步建单消息投递成功: idempotencyKey={}, sessionId={}, messageId={}",
                    orderMessage.idempotencyKey(), orderMessage.sessionId(), receipt.getMessageId());
        } catch (Exception ex) {
            throw new IllegalStateException("异步建单消息投递失败: " + ex.getMessage(), ex);
        }
    }

    Message buildMessage(AsyncOrderMessage orderMessage) {
        String payloadJson = objectMapper.writeValueAsString(orderMessage);
        ClientServiceProvider provider = ClientServiceProvider.loadService();
        return provider.newMessageBuilder()
                .setTopic(topic)
                .setTag(TAG_ASYNC_ORDER_CREATE)
                .setKeys(orderMessage.idempotencyKey())
                .setBody(payloadJson.getBytes(StandardCharsets.UTF_8))
                .build();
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
                        .setTopics(topic)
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
                log.warn("关闭 AsyncOrderProducer 失败: reason={}", ex.getMessage());
            }
        }
    }
}
