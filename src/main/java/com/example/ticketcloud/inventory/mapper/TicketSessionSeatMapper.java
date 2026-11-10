package com.example.ticketcloud.inventory.mapper;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TicketSessionSeatMapper {
    @Select("select count(*) from ticket_session_seat where session_id = #{sessionId}")
    int countBySessionId(@Param("sessionId") Long sessionId);
    @Insert("""
INSERT INTO ticket_session_seat (
            session_id,
            zone_code,
            zone_name,
            row_no,
            seat_label,
            segment_no,
            position_no,
            seat_offset,
            price,
            status
    )
    VALUES (
            #{sessionId},
            #{zoneCode},
            #{zoneName},
            #{rowNo},
            #{seatLabel},
            #{segmentNo},
            #{positionNo},
            #{seatOffset},
            #{price},
            #{status}
        )
""")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(TicketSessionSeat seat);


    @Select("""
    SELECT
        id,
        session_id AS sessionId,
        zone_code AS zoneCode,
        zone_name AS zoneName,
        row_no AS rowNo,
        seat_label AS seatLabel,
        segment_no AS segmentNo,
        position_no AS positionNo,
        seat_offset AS seatOffset,
        price,
        status
    FROM ticket_session_seat
    WHERE session_id = #{sessionId}
    ORDER BY seat_offset ASC
    """)
    List<TicketSessionSeat> findBySessionId(
            @Param("sessionId") Long sessionId);

    @Select("""
    SELECT
        id,
        session_id AS sessionId,
        zone_code AS zoneCode,
        zone_name AS zoneName,
        row_no AS rowNo,
        seat_label AS seatLabel,
        segment_no AS segmentNo,
        position_no AS positionNo,
        seat_offset AS seatOffset,
        price,
        status,
        current_order_id AS currentOrderId,
        hold_until AS holdUntil
    FROM ticket_session_seat
    WHERE id = #{id}
    FOR UPDATE
    """)
    TicketSessionSeat findByIdForUpdate(@Param("id") Long id);

    @Update("""
    UPDATE ticket_session_seat
    SET status = 'HELD',
        current_order_id = #{orderId},
        hold_until = #{holdUntil}
    WHERE id = #{id}
      AND status = 'AVAILABLE'
    """)
    int holdAvailableSeat(
            @Param("id") Long id,
            @Param("orderId") Long orderId,
            @Param("holdUntil") LocalDateTime holdUntil);


}
