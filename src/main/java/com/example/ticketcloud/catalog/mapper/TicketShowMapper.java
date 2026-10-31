package com.example.ticketcloud.catalog.mapper;


import com.example.ticketcloud.catalog.model.TicketShow;
import org.apache.ibatis.annotations.*;


@Mapper
public interface TicketShowMapper {
    @Select("select id , title , description , poster_url as posterUrl , created_at as createdAt , updated_at as updatedAt from ticket_show where id = #{id}")
    TicketShow findById(@Param("id") Long id);

    @Insert("""
    INSERT INTO ticket_show (title, description, poster_url)
    VALUES (#{title}, #{description}, #{posterUrl})
    """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(TicketShow show);
}
