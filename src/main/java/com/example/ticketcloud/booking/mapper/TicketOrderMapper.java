package com.example.ticketcloud.booking.mapper;

import com.example.ticketcloud.booking.model.TicketOrder;
import org.apache.ibatis.annotations.*;

@Mapper
public interface TicketOrderMapper {
    @Insert("""
            INSERT INTO ticket_order (
                user_id, session_id, status, seat_count, total_amount,
                expire_time, idempotency_key, request_hash,
                show_title, venue_name, session_start_time
            ) VALUES (
                #{userId}, #{sessionId}, #{status}, #{seatCount}, #{totalAmount},
                #{expireTime}, #{idempotencyKey}, #{requestHash},
                #{showTitle}, #{venueName}, #{sessionStartTime}
            )
            """)
    @Options(useGeneratedKeys = true , keyProperty = "id")
    int insert(TicketOrder order);

    @Select("""
        SELECT
        id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
                expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
                show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
                closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt

        from ticket_order
        where user_id = #{userId} and idempotency_key = #{idempotencyKey}
            """)
    TicketOrder findByUserIdAndIdempotencyKey(@Param("userId") Long userId , @Param("idempotencyKey") String idempotencyKey);

    @Select("""
        SELECT
        id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
                expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
                show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
                closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt

        from ticket_order
        where user_id = #{userId} and idempotency_key = #{idempotencyKey}
         for update

    """)
    TicketOrder findByUserIdAndIdempotencyKeyForUpdate(@Param("userId") Long userId , @Param("idempotencyKey") String idempotencyKey);

    @Select("""
        SELECT
        id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
                expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
                show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
                closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt

        from ticket_order
        where user_id = #{userId} and id = #{id}
            """)
    TicketOrder findByIdAndUserId(@Param("id") Long id , @Param("userId") Long userId);

    @Select("""
        SELECT
        id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
                expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
                show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
                closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt

        from ticket_order
        where user_id = #{userId} and id = #{id} for update
            """)
    TicketOrder findByIdAndUserIdForUpdate(
            @Param("id") Long id,
            @Param("userId") Long userId);
}
