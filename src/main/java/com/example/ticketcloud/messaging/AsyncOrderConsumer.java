package com.example.ticketcloud.messaging;

import com.example.ticketcloud.application.OrderCreationService;
import com.example.ticketcloud.application.OrderPlacementResult;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.inventory.cache.RedisInventoryPreDeductService;
import com.example.ticketcloud.messaging.model.AsyncOrderMessage;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.consumer.FilterExpression;
import org.apache.rocketmq.client.apis.consumer.FilterExpressionType;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;

/**
 * 热门场次异步建单消费者（TASK-28）：
 * 以受控并发线程数平稳消费建单消息并落库 MySQL；
 * - 幂等重复投递（UK 冲突或已有订单）直接 ACK；
 * - 终态业务失败自动执行 Lua 回滚预扣库存并 ACK；
 * - 瞬时数据库故障返回 FAILURE 触发 Broker 重试。
 */
@Component
public class AsyncOrderConsumer {

    private static final Logger log = LoggerFactory.getLogger(AsyncOrderConsumer.class);

    private final OrderCreationService orderCreationService;
    private final RedisInventoryPreDeductService redisInventoryPreDeductService;
    private final ObjectMapper objectMapper;
    private final boolean asyncQueueEnabled;
    private final boolean rocketMqEnabled;
    private final String endpoints;
    private final String topic;
    private final String consumerGroup;
    private final int consumptionThreads;

    private PushConsumer pushConsumer;

    public AsyncOrderConsumer(
            OrderCreationService orderCreationService,
            RedisInventoryPreDeductService redisInventoryPreDeductService,
            ObjectMapper objectMapper,
            @Value("${ticket.order.async-queue.enabled:false}") boolean asyncQueueEnabled,
            @Value("${ticket.messaging.rocketmq.enabled:false}") boolean rocketMqEnabled,
            @Value("${ticket.messaging.rocketmq.endpoints:localhost:8081}") String endpoints,
            @Value("${ticket.messaging.rocketmq.topic.async-order:ticket-async-order-v1}") String topic,
            @Value("${ticket.messaging.rocketmq.group.async-order:ticket-async-order-cg}") String consumerGroup,
            @Value("${ticket.order.async-queue.consumption-threads:8}") int consumptionThreads) {
        this.orderCreationService = orderCreationService;
        this.redisInventoryPreDeductService = redisInventoryPreDeductService;
        this.objectMapper = objectMapper;
        this.asyncQueueEnabled = asyncQueueEnabled;
        this.rocketMqEnabled = rocketMqEnabled;
        this.endpoints = endpoints;
        this.topic = topic;
        this.consumerGroup = consumerGroup;
        this.consumptionThreads = Math.max(1, consumptionThreads);
    }

    @PostConstruct
    public void start() {
        if (!asyncQueueEnabled || !rocketMqEnabled) {
            return;
        }
        try {
            ClientServiceProvider provider = ClientServiceProvider.loadService();
            ClientConfiguration config = ClientConfiguration.newBuilder()
                    .setEndpoints(endpoints)
                    .setRequestTimeout(Duration.ofSeconds(3))
                    .build();
            FilterExpression filter = new FilterExpression(
                    AsyncOrderProducer.TAG_ASYNC_ORDER_CREATE, FilterExpressionType.TAG);
            this.pushConsumer = provider.newPushConsumerBuilder()
                    .setClientConfiguration(config)
                    .setConsumerGroup(consumerGroup)
                    .setConsumptionThreadCount(consumptionThreads)
                    .setSubscriptionExpressions(Collections.singletonMap(topic, filter))
                    .setMessageListener(messageView -> {
                        String body = StandardCharsets.UTF_8.decode(messageView.getBody()).toString();
                        return handleOrderPayload(body) ? ConsumeResult.SUCCESS : ConsumeResult.FAILURE;
                    })
                    .build();
            log.info("AsyncOrderConsumer 已启动: topic={}, group={}, threads={}",
                    topic, consumerGroup, consumptionThreads);
        } catch (Exception ex) {
            log.warn("启动 AsyncOrderConsumer 失败: reason={}", ex.getMessage());
        }
    }

    /** 解析并执行受控异步建单落库；返回 true 表示可 ACK，false 表示瞬时故障需 Broker 重试。 */
    public boolean handleOrderPayload(String payloadJson) {
        AsyncOrderMessage msg;
        try {
            msg = objectMapper.readValue(payloadJson, AsyncOrderMessage.class);
        } catch (Exception ex) {
            log.error("忽略无法解析的异步建单消息载荷: reason={}", ex.getMessage());
            return true;
        }
        if (msg == null
                || msg.schemaVersion() != 1
                || msg.userId() == null || msg.userId() <= 0
                || msg.sessionId() == null || msg.sessionId() <= 0
                || msg.seatIds() == null || msg.seatIds().isEmpty()
                || msg.idempotencyKey() == null || msg.idempotencyKey().isBlank()
                || msg.requestHash() == null || msg.requestHash().isBlank()) {
            log.error("忽略非法异步建单消息字段: payload={}", payloadJson);
            return true;
        }

        try {
            OrderPlacementResult result = orderCreationService.createManualOrder(
                    msg.userId(), msg.sessionId(), msg.seatIds(), msg.idempotencyKey(), msg.requestHash());
            if (result == null) {
                log.warn("异步建单目标场次不存在，自动回滚 Redis 预扣库存: sessionId={}, key={}",
                        msg.sessionId(), msg.idempotencyKey());
                redisInventoryPreDeductService.rollbackPreDeduct(msg.sessionId(), msg.userId(), msg.seatIds());
            }
            return true;
        } catch (DuplicateKeyException ex) {
            // 并发重复投递命中唯一约束，订单已落库，直接幂等 ACK
            log.info("异步建单幂等重复投递已忽略: userId={}, key={}", msg.userId(), msg.idempotencyKey());
            return true;
        } catch (BusinessConflictException | IllegalArgumentException ex) {
            log.warn("异步建单业务校验未通过，自动回滚 Redis 预扣库存: userId={}, sessionId={}, key={}, reason={}",
                    msg.userId(), msg.sessionId(), msg.idempotencyKey(), ex.getMessage());
            redisInventoryPreDeductService.rollbackPreDeduct(msg.sessionId(), msg.userId(), msg.seatIds());
            return true;
        } catch (Exception ex) {
            log.error("异步建单落库遭遇瞬时异常，将触发 Broker 重试: userId={}, sessionId={}, key={}",
                    msg.userId(), msg.sessionId(), msg.idempotencyKey(), ex);
            return false;
        }
    }

    @PreDestroy
    public void shutdown() {
        if (this.pushConsumer != null) {
            try {
                this.pushConsumer.close();
            } catch (Exception ex) {
                log.warn("关闭 AsyncOrderConsumer 失败: reason={}", ex.getMessage());
            }
        }
    }
}
