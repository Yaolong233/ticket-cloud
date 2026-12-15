package com.example.ticketcloud.messaging.service;

import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.messaging.mapper.OutboxMapper;
import com.example.ticketcloud.messaging.model.OutboxEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/** 在业务数据库事务内原子写入 Outbox 事件，供 Canal CDC 监听 binlog 实时投递 MQ。 */
@Service
public class OutboxService {

    private final OutboxMapper outboxMapper;
    private final DatabaseTimeService databaseTimeService;
    private final boolean enabled;

    public OutboxService(
            OutboxMapper outboxMapper,
            DatabaseTimeService databaseTimeService,
            @Value("${ticket.messaging.outbox.enabled:true}") boolean enabled) {
        this.outboxMapper = outboxMapper;
        this.databaseTimeService = databaseTimeService;
        this.enabled = enabled;
    }

    /** 建单同事务写入订单到期延迟关单事件（ORDER_EXPIRY_DUE）。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordOrderExpiryDue(Long orderId, LocalDateTime expiresAt) {
        if (!enabled || orderId == null || expiresAt == null) {
            return;
        }
        String eventId = UUID.randomUUID().toString();
        String payload = String.format(
                "{\"eventId\":\"%s\",\"schemaVersion\":1,\"orderId\":\"%d\",\"expiresAt\":\"%s\"}",
                eventId, orderId, expiresAt.toInstant(ZoneOffset.UTC));
        insertPendingEvent(eventId, OutboxEvent.TYPE_ORDER_EXPIRY_DUE, payload);
    }

    /** 关单释放座位同事务写入候补唤醒事件（WAITLIST_WAKEUP）。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordWaitlistWakeup(Long sessionId) {
        if (!enabled || sessionId == null) {
            return;
        }
        String eventId = UUID.randomUUID().toString();
        String payload = String.format(
                "{\"eventId\":\"%s\",\"schemaVersion\":1,\"sessionId\":\"%d\"}",
                eventId, sessionId);
        insertPendingEvent(eventId, OutboxEvent.TYPE_WAITLIST_WAKEUP, payload);
    }

    private void insertPendingEvent(String eventId, String eventType, String payload) {
        LocalDateTime now = databaseTimeService.currentUtcTime();
        OutboxEvent event = new OutboxEvent();
        event.setEventId(eventId);
        event.setEventType(eventType);
        event.setSchemaVersion(1);
        event.setPayload(payload);
        event.setStatus(OutboxEvent.STATUS_PENDING);
        event.setAttemptCount(0);
        event.setNextAttemptAt(now);
        if (outboxMapper.insert(event) != 1) {
            throw new IllegalStateException("写入 event_outbox 失败");
        }
    }
}
