package com.example.ticketcloud.booking.mapper;

import com.example.ticketcloud.booking.model.TicketOrder;
import org.apache.ibatis.annotations.*;
import org.springframework.security.core.parameters.P;

import java.time.LocalDateTime;
import java.util.List;

/** 读写订单表。 */
@Mapper
public interface TicketOrderMapper {
    /** 新增一条订单记录并返回受影响行数。 */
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

    /** 按用户和幂等键查询原订单。 */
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

    /** 在事务内按用户和幂等键复查并锁定原订单。 */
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

    /** 按订单编号和用户编号查询本人订单。 */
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

    /** 查询并锁定属于指定用户的订单。 */
    @Select("""
        SELECT
        id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
                expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
                show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
                closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt

        from ticket_order
        where user_id = #{userId} and id = #{id} for update
            """)
    TicketOrder findByIdAndUserIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);

    /** 将待支付订单关闭为取消或过期并记录关闭时间。 */
    @Update("update ticket_order  SET status = #{status} ," +
            "        closed_at = #{closedAt} WHERE id = #{id} " +
            "      AND status = 'PENDING_PAYMENT'")
    int closePendingOrder(@Param("id") Long id , @Param("status") String status , @Param("closedAt") LocalDateTime closedAt);

    @Update("update ticket_order set status = 'PAID' , paid_at = #{paidAt} WHERE id = #{orderId} " +
            "  AND status = 'PENDING_PAYMENT' " +
            "  AND expire_time > #{paidAt} ")
    int markPendingOrderPaid(@Param("orderId") Long orderId , @Param("paidAt") LocalDateTime paidAt);

    @Select("""
                select id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
                expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
                show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
                closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt from ticket_order where id = #{id}

            """)
    TicketOrder findById(@Param("id") Long id);

    @Select("""
                select id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
                expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
                show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
                closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt from ticket_order where id = #{id}
                for update
            """)
    TicketOrder findByIdForUpdate(@Param("id") Long id);

    @Select("""
            select id
            from ticket_order
            where status = 'PENDING_PAYMENT' AND expire_time <= #{now}
            order by expire_time asc , id asc
            limit #{limit}
            """)
    List<Long> findExpiredPendingOrderIds(@Param("now") LocalDateTime now , @Param("limit") int limit);

    @Select("""
    select count(*) from ticket_order where user_id = #{userId}
    """)
    Long counterByUserId(@Param("userId")Long id);

    @Select("""
        select id ,user_id as userId, session_id as sessionId, status, seat_count as seatCount, total_amount as totalAmount,
        expire_time as expireTime, idempotency_key as idempotencyKey, request_hash as requestHash,
        show_title as showTitle, venue_name as venueName, session_start_time as sessionStartTime ,paid_at AS paidAt,
        closed_at AS closedAt ,created_at AS createdAt ,updated_at AS updatedAt from ticket_order WHERE user_id = #{userId} ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}
    """)
    List<TicketOrder> findPageByUserId(@Param("userId") Long userId, @Param("offset") int offset, @Param("limit") int limit);

    /** 统计符合管理端筛选条件的订单总数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM ticket_order
            <where>
                <if test="sessionId != null">
                    AND session_id = #{sessionId}
                </if>
                <if test="status != null">
                    AND status = #{status}
                </if>
            </where>
            </script>
            """)
    long countForAdmin(@Param("sessionId") Long sessionId, @Param("status") String status);

    /** 按场次和状态动态筛选管理端订单分页列表。 */
    @Select("""
            <script>
            SELECT
                id,
                user_id AS userId,
                session_id AS sessionId,
                status,
                seat_count AS seatCount,
                total_amount AS totalAmount,
                expire_time AS expireTime,
                idempotency_key AS idempotencyKey,
                request_hash AS requestHash,
                show_title AS showTitle,
                venue_name AS venueName,
                session_start_time AS sessionStartTime,
                paid_at AS paidAt,
                closed_at AS closedAt,
                created_at AS createdAt,
                updated_at AS updatedAt
            FROM ticket_order
            <where>
                <if test="sessionId != null">
                    AND session_id = #{sessionId}
                </if>
                <if test="status != null">
                    AND status = #{status}
                </if>
            </where>
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<TicketOrder> findPageForAdmin(
            @Param("sessionId") Long sessionId,
            @Param("status") String status,
            @Param("offset") int offset,
            @Param("limit") int limit);
}
