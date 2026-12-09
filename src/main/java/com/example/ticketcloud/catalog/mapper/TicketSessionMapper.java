package com.example.ticketcloud.catalog.mapper;

import com.example.ticketcloud.catalog.model.TicketSession;
import org.apache.ibatis.annotations.*;

import java.util.List;

/** 读写演出场次表。 */
@Mapper
public interface TicketSessionMapper {
    /** 查询演出下的全部场次。 */
    @Select("select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime" +
            ", sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt " +
            " from ticket_session where show_id = #{showId} ORDER BY start_time ASC, id ASC")
    List<TicketSession> findByShowId(@Param("showId") Long showId);

    /** 新增一条演出场次记录并返回受影响行数。 */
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

    /** 按编号查询并加排他锁锁定演出场次记录（管理端写操作专用）。 */
    @Select(" select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime " +
            " , sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt from ticket_session  where id = #{id} for update")
    TicketSession findByIdForUpdate(@Param("id") Long id);

    /** 按编号查询并加共享锁读取演出场次记录（允许买家并发下单，同时互斥管理员停售/修改）。 */
    @Select(" select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime " +
            " , sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt from ticket_session  where id = #{id} for share")
    TicketSession findByIdForShare(@Param("id") Long id);
    /** 根据编号查询演出场次。 */
    @Select(" select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime " +
            " , sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt from ticket_session  where id = #{id}")
    TicketSession findById(@Param("id") Long id);

    /** 将草稿场次更新为已发布。 */
    @Update("update ticket_session set status = 'PUBLISHED' where id = #{id} and status = 'DRAFT'")
    int publishDraft(@Param("id")Long id);

    /** 将已发布场次改为停售。 */
    @Update("update ticket_session set status = 'STOPPED' where id = #{id} and status = 'PUBLISHED'")
    int stopSale(@Param("id") Long id);

    /** 查询演出下已发布或已停售的场次。 */
    @Select("select id , show_id as showId , venue_name as venueName , start_time as startTime , sale_start_time as saleStartTime" +
            ", sale_end_time as saleEndTime , status , max_buy_limit as maxBuyLimit , created_at as createdAt , updated_at as updatedAt " +
            " from ticket_session where show_id = #{showId} AND status IN ('PUBLISHED', 'STOPPED') ORDER BY start_time ASC, id ASC")
    List<TicketSession> findPublicByShowId(@Param("showId") Long showId);


    @Update("""
        UPDATE ticket_session
        SET venue_name = #{venueName},
            start_time = #{startTime},
            sale_start_time = #{saleStartTime},
            sale_end_time = #{saleEndTime},
            max_buy_limit = #{maxBuyLimit}
        WHERE id = #{id} AND status = 'DRAFT'
    """)
    int updateDraft(TicketSession session);
}
