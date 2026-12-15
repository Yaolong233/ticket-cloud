package com.example.ticketcloud.messaging;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.messaging.mapper.OutboxMapper;
import com.example.ticketcloud.messaging.model.OutboxEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 验证 Canal CDC 监听 event_outbox binlog 并投递 MQ、成功标 SENT 及失败指数退避重试。 */
class OutboxCanalRelayTest {

    private CanalEntry.Entry buildOutboxEntry(
            String tableName,
            CanalEntry.EventType eventType,
            String eventId,
            String bizEventType,
            String payload,
            String status) {
        CanalEntry.RowData rowData = CanalEntry.RowData.newBuilder()
                .addAfterColumns(col("event_id", eventId))
                .addAfterColumns(col("event_type", bizEventType))
                .addAfterColumns(col("schema_version", "1"))
                .addAfterColumns(col("payload", payload))
                .addAfterColumns(col("status", status))
                .addAfterColumns(col("attempt_count", "0"))
                .build();

        CanalEntry.RowChange rowChange = CanalEntry.RowChange.newBuilder()
                .setEventType(eventType)
                .addRowDatas(rowData)
                .build();

        CanalEntry.Header header = CanalEntry.Header.newBuilder()
                .setSchemaName("ticket_cloud")
                .setTableName(tableName)
                .setEventType(eventType)
                .build();

        return CanalEntry.Entry.newBuilder()
                .setHeader(header)
                .setEntryType(CanalEntry.EntryType.ROWDATA)
                .setStoreValue(rowChange.toByteString())
                .build();
    }

    private CanalEntry.Column col(String name, String value) {
        return CanalEntry.Column.newBuilder()
                .setName(name)
                .setValue(value)
                .setIsNull(false)
                .build();
    }

    @Test
    void insertPendingOutboxBinlogShouldDispatchAndMarkSent() {
        OutboxMapper mapper = mock(OutboxMapper.class);
        OutboxMessageDispatcher dispatcher = mock(OutboxMessageDispatcher.class);
        DatabaseTimeService clock = mock(DatabaseTimeService.class);
        LocalDateTime now = LocalDateTime.of(2026, 12, 16, 1, 0, 0);
        when(clock.currentUtcTime()).thenReturn(now);
        when(mapper.markSentByEventId(any(), eq(now))).thenReturn(1);

        OutboxDispatchCoordinator coordinator = new OutboxDispatchCoordinator(mapper, dispatcher, clock, 10);
        CanalOutboxRelay relay = new CanalOutboxRelay(
                coordinator, false, "localhost", 11111, "example", "", "", "ticket_cloud\\.event_outbox");

        String eventId = UUID.randomUUID().toString();
        String payload = "{\"eventId\":\"" + eventId + "\",\"orderId\":\"42\"}";
        CanalEntry.Entry insertEntry = buildOutboxEntry(
                "event_outbox", CanalEntry.EventType.INSERT, eventId,
                OutboxEvent.TYPE_ORDER_EXPIRY_DUE, payload, OutboxEvent.STATUS_PENDING);
        // 非 INSERT（如 UPDATE 标 SENT 产生的 binlog）与非 event_outbox 表必须忽略
        CanalEntry.Entry updateEntry = buildOutboxEntry(
                "event_outbox", CanalEntry.EventType.UPDATE, eventId,
                OutboxEvent.TYPE_ORDER_EXPIRY_DUE, payload, OutboxEvent.STATUS_SENT);
        CanalEntry.Entry otherTableEntry = buildOutboxEntry(
                "ticket_order", CanalEntry.EventType.INSERT, eventId,
                OutboxEvent.TYPE_ORDER_EXPIRY_DUE, payload, OutboxEvent.STATUS_PENDING);

        int count = relay.handleEntries(List.of(insertEntry, updateEntry, otherTableEntry));

        assertEquals(1, count);
        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(dispatcher, times(1)).dispatch(captor.capture());
        assertEquals(eventId, captor.getValue().getEventId());
        assertEquals(OutboxEvent.TYPE_ORDER_EXPIRY_DUE, captor.getValue().getEventType());
        verify(mapper, times(1)).markSentByEventId(eventId, now);
    }

    @Test
    void dispatchFailureShouldRecordBackoffAndNotMarkSent() {
        OutboxMapper mapper = mock(OutboxMapper.class);
        OutboxMessageDispatcher dispatcher = mock(OutboxMessageDispatcher.class);
        DatabaseTimeService clock = mock(DatabaseTimeService.class);
        LocalDateTime now = LocalDateTime.of(2026, 12, 16, 1, 0, 0);
        when(clock.currentUtcTime()).thenReturn(now);
        doThrow(new RuntimeException("Broker unavailable")).when(dispatcher).dispatch(any());

        OutboxDispatchCoordinator coordinator = new OutboxDispatchCoordinator(mapper, dispatcher, clock, 10);
        CanalOutboxRelay relay = new CanalOutboxRelay(
                coordinator, false, "localhost", 11111, "example", "", "", "ticket_cloud\\.event_outbox");

        String eventId = UUID.randomUUID().toString();
        CanalEntry.Entry insertEntry = buildOutboxEntry(
                "event_outbox", CanalEntry.EventType.INSERT, eventId,
                OutboxEvent.TYPE_WAITLIST_WAKEUP, "{\"sessionId\":\"7\"}", OutboxEvent.STATUS_PENDING);

        int count = relay.handleEntries(List.of(insertEntry));

        assertEquals(0, count);
        verify(mapper, never()).markSentByEventId(any(), any());
        verify(mapper, times(1)).recordFailureByEventId(
                eq(eventId), eq(now.plusSeconds(1)), eq("Broker unavailable"), anyInt());
    }
}
