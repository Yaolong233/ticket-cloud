package com.example.ticketcloud.booking.mapper;

import com.example.ticketcloud.booking.model.TicketOrderItem;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;

/** 读写订单座位明细表。 */
@Mapper
public interface TicketOrderItemMapper {
    /** 新增一条订单座位明细记录并返回受影响行数。 */
    @Insert("insert into ticket_order_item(order_id, session_seat_id, seat_label, deal_price)" +
            "values (#{orderId} , #{sessionSeatId} , #{seatLabel} , #{dealPrice})")
    int insert(TicketOrderItem item);
}
