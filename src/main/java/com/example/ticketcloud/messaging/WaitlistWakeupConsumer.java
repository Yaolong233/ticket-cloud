package com.example.ticketcloud.messaging;

import com.example.ticketcloud.application.WaitlistScanJob;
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

/** 候补唤醒消费者（TASK-24）：收到释放座位事件后唤醒目标场次候补队列撮合，保留数据库扫描兜底。 */
@Component
public class WaitlistWakeupConsumer {

    private static final Logger log = LoggerFactory.getLogger(WaitlistWakeupConsumer.class);

    private final WaitlistScanJob waitlistScanJob;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final String endpoints;
    private final String topic;
    private final String consumerGroup;

    private PushConsumer pushConsumer;

    public WaitlistWakeupConsumer(
            WaitlistScanJob waitlistScanJob,
            ObjectMapper objectMapper,
            @Value("${ticket.messaging.rocketmq.enabled:false}") boolean enabled,
            @Value("${ticket.messaging.rocketmq.endpoints:localhost:8081}") String endpoints,
            @Value("${ticket.messaging.rocketmq.topic.waitlist-wakeup:ticket-waitlist-v1}") String topic,
            @Value("${ticket.messaging.rocketmq.group.waitlist-wakeup:ticket-waitlist-wakeup-cg}") String consumerGroup) {
        this.waitlistScanJob = waitlistScanJob;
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
            FilterExpression filter = new FilterExpression(OutboxEvent.TYPE_WAITLIST_WAKEUP, FilterExpressionType.TAG);
            this.pushConsumer = provider.newPushConsumerBuilder()
                    .setClientConfiguration(config)
                    .setConsumerGroup(consumerGroup)
                    .setSubscriptionExpressions(Collections.singletonMap(topic, filter))
                    .setMessageListener(messageView -> {
                        String body = StandardCharsets.UTF_8.decode(messageView.getBody()).toString();
                        return handleWakeupPayload(body) ? ConsumeResult.SUCCESS : ConsumeResult.FAILURE;
                    })
                    .build();
            log.info("WaitlistWakeupConsumer 已启动: topic={}, group={}", topic, consumerGroup);
        } catch (Exception ex) {
            log.warn("启动 WaitlistWakeupConsumer 失败（数据库定时候补扫描将继续兜底）: reason={}", ex.getMessage());
        }
    }

    /** 解析并唤醒目标场次候补队列；返回 true 表示可 ACK，false 表示可重试故障。 */
    public boolean handleWakeupPayload(String payloadJson) {
        Long sessionId;
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            int schemaVersion = root.path("schemaVersion").asInt(0);
            if (schemaVersion != 1) {
                log.error("忽略不支持的 WAITLIST_WAKEUP 事件版本: version={}", schemaVersion);
                return true;
            }
            String sessionIdText = root.path("sessionId").asText("");
            if (!sessionIdText.matches("[1-9][0-9]{0,18}")) {
                log.error("忽略无效 WAITLIST_WAKEUP 事件 sessionId: value={}", sessionIdText);
                return true;
            }
            sessionId = Long.parseLong(sessionIdText);
        } catch (Exception ex) {
            log.error("忽略无法解析的 WAITLIST_WAKEUP 载荷: reason={}", ex.getMessage());
            return true;
        }

        try {
            waitlistScanJob.matchSessionWaitlists(sessionId);
            return true;
        } catch (Exception ex) {
            log.error("消费 WAITLIST_WAKEUP 触发候补撮合失败，将触发重试: sessionId={}", sessionId, ex);
            return false;
        }
    }

    @PreDestroy
    public void shutdown() {
        if (this.pushConsumer != null) {
            try {
                this.pushConsumer.close();
            } catch (Exception ex) {
                log.warn("关闭 WaitlistWakeupConsumer 失败: reason={}", ex.getMessage());
            }
        }
    }
}
