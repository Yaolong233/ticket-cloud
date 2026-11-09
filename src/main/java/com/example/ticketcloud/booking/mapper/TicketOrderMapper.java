package com.example.ticketcloud.booking.mapper;

import com.example.ticketcloud.booking.model.TicketOrder;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;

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
}
