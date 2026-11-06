package com.example.ticketcloud.catalog.mapper;

import com.example.ticketcloud.catalog.model.TicketSession;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface TicketSessionMapper {
    @Select("select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime" +
            ", sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt " +
            " from ticket_session where show_id = #{showId} ORDER BY start_time ASC, id ASC")
    List<TicketSession> findByShowId(@Param("showId") Long showId);

    @Insert("""
    INSERT INTO ticket_session (
        show_id,
        venue_name,
        start_time,
        sale_start_time,
        sale_end_time,
        status,
        max_buy_limit
    )
    VALUES (
        #{showId},
        #{venueName},
        #{startTime},
        #{saleStartTime},
        #{saleEndTime},
        #{status},
        #{maxBuyLimit}
    )
    """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(TicketSession session);

    @Select(" select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime " +
            " , sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt from ticket_session  where id = #{id} for update")
    TicketSession findByIdForUpdate(@Param("id") Long id);
    @Select(" select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime " +
            " , sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt from ticket_session  where id = #{id}")
    TicketSession findById(@Param("id") Long id);

    @Update("update ticket_session set status = 'PUBLISHED' where id = #{id} and status = 'DRAFT'")
    int publishDraft(@Param("id")Long id);

    @Update("update ticket_session set status = 'STOPPED' where id = #{id} and status = 'PUBLISHED'")
    int stopSale(@Param("id") Long id);

    @Select("select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime" +
            ", sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt " +
            " from ticket_session where show_id = #{showId} AND status IN ('PUBLISHED', 'STOPPED') ORDER BY start_time ASC, id ASC")
    List<TicketSession> findPublicByShowId(@Param("showId") Long showId);
}
