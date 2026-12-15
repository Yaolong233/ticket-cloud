package com.example.ticketcloud.messaging;

import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.messaging.mapper.OutboxMapper;
import com.example.ticketcloud.messaging.model.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 协调 Outbox 事件在事务外投递 MQ，并在收到确认后标 SENT 或按指数退避记录失败重试。 */
@Component
public class OutboxDispatchCoordinator {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatchCoordinator.class);

    private final OutboxMapper outboxMapper;
    private final OutboxMessageDispatcher dispatcher;
    private final DatabaseTimeService databaseTimeService;
    private final int maxAttempts;

    public OutboxDispatchCoordinator(
            OutboxMapper outboxMapper,
            OutboxMessageDispatcher dispatcher,
            DatabaseTimeService databaseTimeService,
            @Value("${ticket.messaging.outbox.max-attempts:10}") int maxAttempts) {
        this.outboxMapper = outboxMapper;
        this.dispatcher = dispatcher;
        this.databaseTimeService = databaseTimeService;
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    /** 投递单条 PENDING 事件：成功标 SENT，失败按 1s -> 2s -> 4s ... <= 60s 指数退避，超限标 FAILED。 */
    public boolean dispatchEvent(OutboxEvent event) {
        if (event == null || event.getEventId() == null) {
            return false;
        }
        if (!OutboxEvent.STATUS_PENDING.equals(event.getStatus())) {
            return false;
        }
        try {
            dispatcher.dispatch(event);
            LocalDateTime sentAt = databaseTimeService.currentUtcTime();
            int updated = outboxMapper.markSentByEventId(event.getEventId(), sentAt);
            return updated == 1;
        } catch (Exception ex) {
            int currentAttempts = event.getAttemptCount() != null ? event.getAttemptCount() : 0;
            long backoffSeconds = Math.min(60L, 1L << Math.min(currentAttempts, 6));
            LocalDateTime nextAttemptAt = databaseTimeService.currentUtcTime().plusSeconds(backoffSeconds);
            String sanitizedError = sanitizeError(ex.getMessage());
            outboxMapper.recordFailureByEventId(event.getEventId(), nextAttemptAt, sanitizedError, maxAttempts);
            log.warn("Outbox 事件投递失败，已安排指数退避重试: eventId={}, eventType={}, attempt={}, backoffSec={}, reason={}",
                    event.getEventId(), event.getEventType(), currentAttempts + 1, backoffSeconds, sanitizedError);
            return false;
        }
    }

    private String sanitizeError(String message) {
        if (message == null || message.isBlank()) {
            return "Broker dispatch failed";
        }
        String singleLine = message.replace('\r', ' ').replace('\n', ' ').trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
