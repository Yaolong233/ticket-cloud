package com.example.ticketcloud.catalog.mapper;


import com.example.ticketcloud.catalog.model.TicketShow;
import org.apache.ibatis.annotations.*;


/** 读写演出项目表。 */
@Mapper
public interface TicketShowMapper {
    /** 根据编号查询演出项目。 */
    @Select("select id , title , description , poster_url as posterUrl , created_at as createdAt , updated_at as updatedAt from ticket_show where id = #{id}")
    TicketShow findById(@Param("id") Long id);

    /** 新增一条演出项目记录并返回受影响行数。 */
    @Insert("""
    INSERT INTO ticket_show (title, description, poster_url)
    VALUES (#{title}, #{description}, #{posterUrl})
    """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(TicketShow show);
}
