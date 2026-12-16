package com.example.ticketcloud.messaging;

import com.example.ticketcloud.application.OrderExpiryService;
import com.example.ticketcloud.messaging.model.OutboxEvent;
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
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;

/** 订单到期延迟关单消费者（TASK-24）：校验载荷后调用幂等关单事务，提交成功后确认消费。 */
@Component
public class OrderExpiryConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrderExpiryConsumer.class);

    private final OrderExpiryService orderExpiryService;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final String endpoints;
    private final String topic;
    private final String consumerGroup;

    private PushConsumer pushConsumer;

    public OrderExpiryConsumer(
            OrderExpiryService orderExpiryService,
            ObjectMapper objectMapper,
            @Value("${ticket.messaging.rocketmq.enabled:false}") boolean enabled,
            @Value("${ticket.messaging.rocketmq.endpoints:localhost:8081}") String endpoints,
            @Value("${ticket.messaging.rocketmq.topic.order-expiry:ticket-order-expiry-v1}") String topic,
            @Value("${ticket.messaging.rocketmq.group.order-expiry:ticket-order-expiry-cg}") String consumerGroup) {
        this.orderExpiryService = orderExpiryService;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.endpoints = endpoints;
        this.topic = topic;
        this.consumerGroup = consumerGroup;
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            return;
        }
        try {
            ClientServiceProvider provider = ClientServiceProvider.loadService();
            ClientConfiguration config = ClientConfiguration.newBuilder()
                    .setEndpoints(endpoints)
                    .setRequestTimeout(Duration.ofSeconds(3))
                    .build();
            FilterExpression filter = new FilterExpression(OutboxEvent.TYPE_ORDER_EXPIRY_DUE, FilterExpressionType.TAG);
            this.pushConsumer = provider.newPushConsumerBuilder()
                    .setClientConfiguration(config)
                    .setConsumerGroup(consumerGroup)
                    .setSubscriptionExpressions(Collections.singletonMap(topic, filter))
                    .setMessageListener(messageView -> {
                        String body = StandardCharsets.UTF_8.decode(messageView.getBody()).toString();
                        return handleExpiryPayload(body) ? ConsumeResult.SUCCESS : ConsumeResult.FAILURE;
                    })
                    .build();
            log.info("OrderExpiryConsumer 已启动: topic={}, group={}", topic, consumerGroup);
        } catch (Exception ex) {
            log.warn("启动 OrderExpiryConsumer 失败（数据库定时关单将继续兜底）: reason={}", ex.getMessage());
        }
    }

    /** 解析并执行幂等单笔关单；返回 true 表示可 ACK（已处理或无效毒丸已记录），false 表示可重试故障。 */
    public boolean handleExpiryPayload(String payloadJson) {
        Long orderId;
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            int schemaVersion = root.path("schemaVersion").asInt(0);
            if (schemaVersion != 1) {
                log.error("忽略不支持的 ORDER_EXPIRY_DUE 事件版本: version={}", schemaVersion);
                return true;
            }
            String orderIdText = root.path("orderId").asText("");
            if (!orderIdText.matches("[1-9][0-9]{0,18}")) {
                log.error("忽略无效 ORDER_EXPIRY_DUE 事件 orderId: value={}", orderIdText);
                return true;
            }
            orderId = Long.parseLong(orderIdText);
        } catch (Exception ex) {
            log.error("忽略无法解析的 ORDER_EXPIRY_DUE 载荷: reason={}", ex.getMessage());
            return true;
        }

        try {
            orderExpiryService.expireSingleOrder(orderId);
            return true;
        } catch (Exception ex) {
            log.error("消费 ORDER_EXPIRY_DUE 执行关单失败，将触发重试: orderId={}", orderId, ex);
            return false;
        }
    }

    @PreDestroy
    public void shutdown() {
        if (this.pushConsumer != null) {
            try {
                this.pushConsumer.close();
            } catch (Exception ex) {
                log.warn("关闭 OrderExpiryConsumer 失败: reason={}", ex.getMessage());
            }
        }
    }
}
