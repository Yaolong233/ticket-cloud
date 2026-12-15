package com.example.ticketcloud.messaging;

import com.example.ticketcloud.messaging.model.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 默认本地日志投递器，在未接入 RocketMQ Broker 时保证 Canal CDC 链路可独立运行与演练。 */
@Component
public class LoggingOutboxMessageDispatcher implements OutboxMessageDispatcher {

    private static final Logger log = LoggerFactory.getLogger(LoggingOutboxMessageDispatcher.class);

    @Override
    public void dispatch(OutboxEvent event) {
        log.info("Outbox 事件投递（默认日志通道）: eventId={}, eventType={}, schemaVersion={}",
                event.getEventId(), event.getEventType(), event.getSchemaVersion());
    }
}
