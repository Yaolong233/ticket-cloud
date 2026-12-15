package com.example.ticketcloud.messaging.mapper;

import com.example.ticketcloud.messaging.model.OutboxEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** 读写本地消息表 event_outbox。 */
@Mapper
public interface OutboxMapper {

    String SELECT_COLUMNS = """
            id,
            event_id AS eventId,
            event_type AS eventType,
            schema_version AS schemaVersion,
            payload,
            status,
            attempt_count AS attemptCount,
            next_attempt_at AS nextAttemptAt,
            created_at AS createdAt,
            sent_at AS sentAt,
            last_error AS lastError
            """;

    @Insert("""
            INSERT INTO event_outbox (
                event_id, event_type, schema_version, payload, status, attempt_count, next_attempt_at
            ) VALUES (
                #{eventId}, #{eventType}, #{schemaVersion}, #{payload}, #{status}, #{attemptCount}, #{nextAttemptAt}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OutboxEvent event);

    @Select("SELECT " + SELECT_COLUMNS + " FROM event_outbox WHERE event_id = #{eventId}")
    OutboxEvent findByEventId(@Param("eventId") String eventId);

    @Select("""
            SELECT """ + SELECT_COLUMNS + """
            FROM event_outbox
            WHERE status = 'PENDING' AND next_attempt_at <= #{now}
            ORDER BY next_attempt_at ASC, id ASC
            LIMIT #{limit}
            """)
    List<OutboxEvent> findDuePendingEvents(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Update("""
            UPDATE event_outbox
            SET status = 'SENT', sent_at = #{sentAt}, last_error = NULL
            WHERE event_id = #{eventId} AND status = 'PENDING'
            """)
    int markSentByEventId(@Param("eventId") String eventId, @Param("sentAt") LocalDateTime sentAt);

    @Update("""
            UPDATE event_outbox
            SET attempt_count = attempt_count + 1,
                status = CASE WHEN attempt_count + 1 >= #{maxAttempts} THEN 'FAILED' ELSE 'PENDING' END,
                next_attempt_at = #{nextAttemptAt},
                last_error = #{lastError}
            WHERE event_id = #{eventId} AND status = 'PENDING'
            """)
    int recordFailureByEventId(
            @Param("eventId") String eventId,
            @Param("nextAttemptAt") LocalDateTime nextAttemptAt,
            @Param("lastError") String lastError,
            @Param("maxAttempts") int maxAttempts);
}
