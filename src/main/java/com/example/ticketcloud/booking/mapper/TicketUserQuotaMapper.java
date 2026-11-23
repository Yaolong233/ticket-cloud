package com.example.ticketcloud.booking.mapper;

import com.example.ticketcloud.booking.model.TicketUserQuota;
import org.apache.ibatis.annotations.*;
import org.springframework.security.core.parameters.P;

/** 读写用户在单个场次的购票额度表。 */
@Mapper
public interface TicketUserQuotaMapper {
    /** 新增一条用户在单个场次的购票额度记录并返回受影响行数。 */
    @Insert("insert into ticket_user_quota(user_id , session_id) values (#{userId} , #{sessionId})")
    int insert(@Param("userId") Long userId , @Param("sessionId") Long sessionId);
    /** 锁定用户在指定场次的额度记录。 */
    @Select("select user_id as userId , session_id as sessionId , held_count as heldCount , paid_count as paidCount " +
            "from ticket_user_quota where user_id = #{userId} and session_id = #{sessionId} for update")
    TicketUserQuota findByUserIdAndSessionIdForUpdate(@Param("userId") Long userId, @Param("sessionId") Long sessionId);
    /** 增加用户在本场次待支付订单占用的票数。 */
    @Update("update ticket_user_quota set held_count = held_count + #{count} where user_id = #{userId} and session_id = #{sessionId}")
    int increaseHeldCount(
            @Param("userId") Long userId,
            @Param("sessionId") Long sessionId,
            @Param("count") int count);

    @Update("update ticket_user_quota set held_count = held_count - #{count} where user_id = #{userId} and session_id = #{sessionId} and held_count >= #{count}")
    int decreaseHeldCount(@Param("userId")Long userId , @Param("sessionId")Long sessionId , @Param("count") int count);

    @Update("update ticket_user_quota set held_count = held_count - #{count} , paid_count = paid_count + #{count} where user_id = #{userId} and session_id = #{sessionId} and held_count >= #{count}")
    int moveHeldQuotaToPaid(@Param("userId")Long userId , @Param("sessionId")Long sessionId , @Param("count") int count);

    @Insert("""
        INSERT INTO ticket_user_quota (user_id, session_id, held_count, paid_count)
        VALUES (#{userId}, #{sessionId}, 0, 0)
        ON DUPLICATE KEY UPDATE held_count = held_count
    """)
    int ensureUserQuotaExist(@Param("userId")Long userId , @Param("sessionId")Long sessionId);
}
