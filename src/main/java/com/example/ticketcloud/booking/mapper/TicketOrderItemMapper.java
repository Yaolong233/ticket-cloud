package com.example.ticketcloud.booking.mapper;

import com.example.ticketcloud.booking.model.TicketOrderItem;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 读写订单座位明细表。 */
@Mapper
public interface TicketOrderItemMapper {
    /** 新增一条订单座位明细记录并返回受影响行数。 */
    @Insert("insert into ticket_order_item(order_id, session_seat_id, seat_label, deal_price)" +
            "values (#{orderId} , #{sessionSeatId} , #{seatLabel} , #{dealPrice})")
    int insert(TicketOrderItem item);

    /** 按订单编号查询该订单关联的全部座位编号。 */
    @Select("SELECT session_seat_id FROM ticket_order_item WHERE order_id = #{orderId} ORDER BY session_seat_id ASC")
    List<Long> findSeatIdsByOrderId(@Param("orderId") Long orderId);
}
