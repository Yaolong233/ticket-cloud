package com.example.ticketcloud.messaging;

import com.example.ticketcloud.common.resilience.DistributedJobLock;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.messaging.mapper.OutboxMapper;
import com.example.ticketcloud.messaging.model.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/** Outbox 低频补偿发布器：在 Canal 重启或 Broker 短暂不可用时兜底补发到期的 PENDING 事件。 */
@Component
public class OutboxCompensationPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxCompensationPublisher.class);

    private final OutboxMapper outboxMapper;
    private final OutboxDispatchCoordinator dispatchCoordinator;
    private final DatabaseTimeService databaseTimeService;
    private final DistributedJobLock distributedJobLock;
    private final boolean enabled;
    private final int batchSize;

    @Autowired
    public OutboxCompensationPublisher(
            OutboxMapper outboxMapper,
            OutboxDispatchCoordinator dispatchCoordinator,
            DatabaseTimeService databaseTimeService,
            DistributedJobLock distributedJobLock,
            @Value("${ticket.messaging.outbox.compensation.enabled:false}") boolean enabled,
            @Value("${ticket.messaging.outbox.compensation.batch-size:100}") int batchSize) {
        this.outboxMapper = outboxMapper;
        this.dispatchCoordinator = dispatchCoordinator;
        this.databaseTimeService = databaseTimeService;
        this.distributedJobLock = distributedJobLock;
        this.enabled = enabled;
        this.batchSize = Math.max(1, batchSize);
    }

    public OutboxCompensationPublisher(
            OutboxMapper outboxMapper,
            OutboxDispatchCoordinator dispatchCoordinator,
            DatabaseTimeService databaseTimeService,
            boolean enabled,
            int batchSize) {
        this(outboxMapper, dispatchCoordinator, databaseTimeService, null, enabled, batchSize);
    }

    @Scheduled(fixedDelayString = "${ticket.messaging.outbox.compensation-interval-ms:30000}")
    public void sweepDuePendingEvents() {
        if (!enabled) {
            return;
        }
        Runnable task = () -> {
            try {
                LocalDateTime now = databaseTimeService.currentUtcTime();
                List<OutboxEvent> dueEvents = outboxMapper.findDuePendingEvents(now, batchSize);
                for (OutboxEvent event : dueEvents) {
                    dispatchCoordinator.dispatchEvent(event);
                }
            } catch (Exception ex) {
                log.warn("Outbox 补偿发布本轮跳过: reason={}", ex.getMessage());
            }
        };
        if (distributedJobLock != null) {
            distributedJobLock.runWithLock("outbox-compensation", 45L, task);
        } else {
            task.run();
        }
    }
}
