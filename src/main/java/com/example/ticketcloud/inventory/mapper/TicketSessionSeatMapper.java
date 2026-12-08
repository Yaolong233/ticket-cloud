package com.example.ticketcloud.inventory.mapper;

import com.example.ticketcloud.booking.model.TicketOrder;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.apache.ibatis.annotations.*;
import org.springframework.security.core.parameters.P;

import java.time.LocalDateTime;
import java.util.List;

/** 读写场次座位表。 */
@Mapper
public interface TicketSessionSeatMapper {
    /** 统计指定场次的座位数量。 */
    @Select("select count(*) from ticket_session_seat where session_id = #{sessionId}")
    int countBySessionId(@Param("sessionId") Long sessionId);
    /** 新增一条场次座位记录并返回受影响行数。 */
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


    /** 按场次编号查询座位列表。 */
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

    /** 按编号查询并锁定场次座位记录。 */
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

    /** 将空闲座位关联到待支付订单并记录占用期限。 */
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


    @Update("update ticket_session_seat set status = 'AVAILABLE' , current_order_id = null , hold_until = null where session_id = #{sessionId} and  current_order_id = #{orderId} and status = 'HELD'")
    int releaseHeldSeatsByOrder(@Param("sessionId") Long sessionId , @Param("orderId") Long orderId);


    @Update("update  ticket_session_seat set status = 'SOLD' , hold_until = null where session_id = #{sessionId} and current_order_id = #{orderId} and status = 'HELD'")
    int markHeldSeatsSoldByOrder(@Param("sessionId") Long sessionId , @Param("orderId") Long orderId);

    /** 按场次和区域查询座位，并按物理排、段、位置升序排列，供自动连座滑动窗口扫描。 */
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
      AND zone_code = #{zoneCode}
    ORDER BY row_no ASC, segment_no ASC, position_no ASC, id ASC
    """)
    List<TicketSessionSeat> findBySessionIdAndZoneCodeOrdered(
            @Param("sessionId") Long sessionId,
            @Param("zoneCode") String zoneCode);

    /** 统计指定场次某区域下的座位数，用于判断区域是否存在。 */
    @Select("SELECT COUNT(*) FROM ticket_session_seat WHERE session_id = #{sessionId} AND zone_code = #{zoneCode}")
    int countBySessionIdAndZoneCode(
            @Param("sessionId") Long sessionId,
            @Param("zoneCode") String zoneCode);
}
