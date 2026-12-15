package com.example.ticketcloud.messaging;

import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.client.CanalConnectors;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.alibaba.otter.canal.protocol.Message;
import com.example.ticketcloud.messaging.model.OutboxEvent;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 Canal CDC 的 Log-based Outbox 中继器：
 * 专门监听 MySQL 中 ticket_cloud.event_outbox 表的 INSERT binlog，
 * 业务同事务提交后毫秒级解析事件并推送到 MQ，免去高频定时轮询数据库开销。
 */
@Component
public class CanalOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(CanalOutboxRelay.class);
    private static final String OUTBOX_TABLE_NAME = "event_outbox";

    private final OutboxDispatchCoordinator dispatchCoordinator;
    private final boolean enabled;
    private final String host;
    private final int port;
    private final String destination;
    private final String username;
    private final String password;
    private final String subscribeFilter;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread workerThread;

    public CanalOutboxRelay(
            OutboxDispatchCoordinator dispatchCoordinator,
            @Value("${ticket.messaging.canal.enabled:false}") boolean enabled,
            @Value("${ticket.messaging.canal.host:localhost}") String host,
            @Value("${ticket.messaging.canal.port:11111}") int port,
            @Value("${ticket.messaging.canal.destination:example}") String destination,
            @Value("${ticket.messaging.canal.username:}") String username,
            @Value("${ticket.messaging.canal.password:}") String password,
            @Value("${ticket.messaging.canal.filter:ticket_cloud\\\\.event_outbox}") String subscribeFilter) {
        this.dispatchCoordinator = dispatchCoordinator;
        this.enabled = enabled;
        this.host = host;
        this.port = port;
        this.destination = destination;
        this.username = username;
        this.password = password;
        this.subscribeFilter = subscribeFilter;
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            return;
        }
        if (running.compareAndSet(false, true)) {
            workerThread = new Thread(this::pollLoop, "canal-outbox-relay");
            workerThread.setDaemon(true);
            workerThread.start();
            log.info("Canal CDC Outbox 监听器已启动: host={}, port={}, destination={}, filter={}",
                    host, port, destination, subscribeFilter);
        }
    }

    @PreDestroy
    public void stop() {
        running.set(false);
        if (workerThread != null) {
            workerThread.interrupt();
        }
    }

    private void pollLoop() {
        while (running.get()) {
            CanalConnector connector = CanalConnectors.newSingleConnector(
                    new InetSocketAddress(host, port), destination, username, password);
            try {
                connector.connect();
                connector.subscribe(subscribeFilter);
                connector.rollback();
                while (running.get()) {
                    Message message = connector.getWithoutAck(100);
                    long batchId = message.getId();
                    List<CanalEntry.Entry> entries = message.getEntries();
                    if (batchId == -1 || entries == null || entries.isEmpty()) {
                        Thread.sleep(200L);
                        continue;
                    }
                    handleEntries(entries);
                    connector.ack(batchId);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                log.warn("Canal CDC 连接或消费异常，3 秒后重连（期间由补偿发布器兜底）: reason={}", ex.getMessage());
                try {
                    Thread.sleep(3000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            } finally {
                try {
                    connector.disconnect();
                } catch (Exception ignored) {
                    // 忽略断开异常
                }
            }
        }
    }

    /** 解析一批 Canal binlog Entry，仅消费 event_outbox 表的 INSERT PENDING 行并投递 MQ。 */
    public int handleEntries(List<CanalEntry.Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return 0;
        }
        int dispatched = 0;
        for (CanalEntry.Entry entry : entries) {
            if (entry.getEntryType() != CanalEntry.EntryType.ROWDATA) {
                continue;
            }
            if (!OUTBOX_TABLE_NAME.equalsIgnoreCase(entry.getHeader().getTableName())) {
                continue;
            }
            CanalEntry.RowChange rowChange;
            try {
                rowChange = CanalEntry.RowChange.parseFrom(entry.getStoreValue());
            } catch (Exception ex) {
                log.error("解析 Canal RowChange 失败", ex);
                continue;
            }
            if (rowChange.getEventType() != CanalEntry.EventType.INSERT) {
                continue;
            }
            for (CanalEntry.RowData rowData : rowChange.getRowDatasList()) {
                OutboxEvent event = parseRowToOutboxEvent(rowData.getAfterColumnsList());
                if (event != null && OutboxEvent.STATUS_PENDING.equals(event.getStatus())) {
                    if (dispatchCoordinator.dispatchEvent(event)) {
                        dispatched++;
                    }
                }
            }
        }
        return dispatched;
    }

    private OutboxEvent parseRowToOutboxEvent(List<CanalEntry.Column> columns) {
        if (columns == null || columns.isEmpty()) {
            return null;
        }
        Map<String, String> values = new HashMap<>(columns.size());
        for (CanalEntry.Column col : columns) {
            if (!col.getIsNull()) {
                values.put(col.getName().toLowerCase(), col.getValue());
            }
        }
        String eventId = values.get("event_id");
        String eventType = values.get("event_type");
        String payload = values.get("payload");
        String status = values.get("status");
        if (eventId == null || eventType == null || payload == null || status == null) {
            return null;
        }
        OutboxEvent event = new OutboxEvent();
        event.setEventId(eventId);
        event.setEventType(eventType);
        event.setPayload(payload);
        event.setStatus(status);
        event.setSchemaVersion(Integer.parseInt(values.getOrDefault("schema_version", "1")));
        event.setAttemptCount(Integer.parseInt(values.getOrDefault("attempt_count", "0")));
        return event;
    }
}
