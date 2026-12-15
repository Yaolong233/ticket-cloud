package com.example.ticketcloud.waitlist.mapper;

import com.example.ticketcloud.waitlist.model.TicketWaitlist;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** 读写数据库候补申请表 ticket_waitlist。 */
@Mapper
public interface TicketWaitlistMapper {

    String SELECT_COLUMNS = """
            id,
            user_id AS userId,
            session_id AS sessionId,
            zone_code AS zoneCode,
            need_count AS needCount,
            status,
            terminal_reason AS terminalReason,
            fulfilled_order_id AS fulfilledOrderId,
            request_key AS requestKey,
            request_hash AS requestHash,
            expire_time AS expireTime,
            created_at AS createdAt,
            updated_at AS updatedAt
            """;

    @Insert("""
            INSERT INTO ticket_waitlist (
                user_id, session_id, zone_code, need_count, status,
                terminal_reason, fulfilled_order_id, request_key, request_hash, expire_time
            ) VALUES (
                #{userId}, #{sessionId}, #{zoneCode}, #{needCount}, #{status},
                #{terminalReason}, #{fulfilledOrderId}, #{requestKey}, #{requestHash}, #{expireTime}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(TicketWaitlist waitlist);

    @Select("SELECT " + SELECT_COLUMNS + " FROM ticket_waitlist WHERE id = #{id}")
    TicketWaitlist findById(@Param("id") Long id);

    @Select("SELECT " + SELECT_COLUMNS + " FROM ticket_waitlist WHERE id = #{id} FOR UPDATE")
    TicketWaitlist findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT " + SELECT_COLUMNS + " FROM ticket_waitlist WHERE id = #{id} AND user_id = #{userId}")
    TicketWaitlist findByIdAndUserId(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT " + SELECT_COLUMNS + " FROM ticket_waitlist WHERE id = #{id} AND user_id = #{userId} FOR UPDATE")
    TicketWaitlist findByIdAndUserIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT " + SELECT_COLUMNS + " FROM ticket_waitlist WHERE user_id = #{userId} AND request_key = #{requestKey}")
    TicketWaitlist findByUserIdAndRequestKey(@Param("userId") Long userId, @Param("requestKey") String requestKey);

    @Select("""
            SELECT COUNT(*) FROM ticket_waitlist
            WHERE user_id = #{userId}
              AND session_id = #{sessionId}
              AND zone_code = #{zoneCode}
              AND status = 'WAITING'
            """)
    int countActiveWaiting(
            @Param("userId") Long userId,
            @Param("sessionId") Long sessionId,
            @Param("zoneCode") String zoneCode);

    @Update("""
            UPDATE ticket_waitlist
            SET status = 'CANCELLED', terminal_reason = #{terminalReason}
            WHERE id = #{id} AND status = 'WAITING'
            """)
    int cancelWaiting(@Param("id") Long id, @Param("terminalReason") String terminalReason);

    @Update("""
            UPDATE ticket_waitlist
            SET status = #{status}, terminal_reason = #{terminalReason}
            WHERE id = #{id} AND status = 'WAITING'
            """)
    int markTerminal(
            @Param("id") Long id,
            @Param("status") String status,
            @Param("terminalReason") String terminalReason);

    @Update("""
            UPDATE ticket_waitlist
            SET status = 'FULFILLED', fulfilled_order_id = #{orderId}, terminal_reason = NULL
            WHERE id = #{id} AND status = 'WAITING' AND fulfilled_order_id IS NULL
            """)
    int markFulfilled(@Param("id") Long id, @Param("orderId") Long orderId);

    @Select("SELECT COUNT(*) FROM ticket_waitlist WHERE user_id = #{userId}")
    long countByUserId(@Param("userId") Long userId);

    @Select("SELECT " + SELECT_COLUMNS + " FROM ticket_waitlist WHERE user_id = #{userId} ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}")
    List<TicketWaitlist> findPageByUserId(
            @Param("userId") Long userId,
            @Param("offset") int offset,
            @Param("limit") int limit);

    /** 按申请顺序查询某场次下等待撮合的候补 ID（命中 idx_waitlist_match）。 */
    @Select("""
            SELECT id FROM ticket_waitlist
            WHERE session_id = #{sessionId} AND status = 'WAITING'
            ORDER BY created_at ASC, id ASC
            LIMIT #{limit}
            """)
    List<Long> findWaitingIdsBySession(@Param("sessionId") Long sessionId, @Param("limit") int limit);

    /** 查询已到期的 WAITING 候补 ID（命中 idx_waitlist_expiry）。 */
    @Select("""
            SELECT id FROM ticket_waitlist
            WHERE status = 'WAITING' AND expire_time <= #{now}
            ORDER BY expire_time ASC, id ASC
            LIMIT #{limit}
            """)
    List<Long> findExpiredWaitingIds(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /** 查询当前存在 WAITING 候补的活跃场次 ID（供定时兜底扫描）。 */
    @Select("""
            SELECT DISTINCT session_id FROM ticket_waitlist
            WHERE status = 'WAITING'
            LIMIT #{limit}
            """)
    List<Long> findActiveWaitingSessionIds(@Param("limit") int limit);
}
