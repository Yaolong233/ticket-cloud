package com.example.ticketcloud.inventory.mapper;

import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.apache.ibatis.annotations.*;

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


}
