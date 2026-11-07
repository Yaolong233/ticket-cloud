package com.example.ticketcloud.booking.mapper;

import com.example.ticketcloud.booking.model.TicketUserQuota;
import org.apache.ibatis.annotations.*;

@Mapper
public interface TicketUserQuotaMapper {
    @Insert("insert into ticket_user_quota(user_id , session_id) values (#{userId} , #{sessionId})")
    int insert(@Param("userId") Long userId , @Param("sessionId") Long sessionId);
    @Select("select user_id as userId , session_id as sessionId , held_count as heldCount , paid_count as paidCount " +
            "from ticket_user_quota where user_id = #{userId} and session_id = #{sessionId} for update")
    TicketUserQuota findByUserIdAndSessionIdForUpdate(@Param("userId") Long userId, @Param("sessionId") Long sessionId);
    @Update("update ticket_user_quota set held_count = held_count + #{count} where user_id = #{userId} and session_id = #{sessionId}")
    int increaseHeldCount(
            @Param("userId") Long userId,
            @Param("sessionId") Long sessionId,
            @Param("count") int count);
}
