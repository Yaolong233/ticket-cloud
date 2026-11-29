package com.example.ticketcloud.catalog.mapper;


import com.example.ticketcloud.catalog.model.TicketShow;
import org.apache.ibatis.annotations.*;

import java.util.List;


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

    @Select("select id , title , description , poster_url as posterUrl , created_at as createdAt , updated_at as updatedAt from ticket_show where id = #{id} and exists(select 1 from ticket_session s where s.show_id = ticket_show.id and s.status in ('PUBLISHED' , 'STOPPED')) ")
    TicketShow findPublicById(@Param("id") Long id);

    @Select("select  count(*) from ticket_show where exists(select 1 from ticket_session s where s.show_id = ticket_show.id and s.status in ('PUBLISHED' , 'STOPPED'))")
    Long countPublicShows();

    @Select("""
    SELECT id, title, description, poster_url AS posterUrl, created_at AS createdAt, updated_at AS updatedAt 
    FROM ticket_show 
    WHERE EXISTS (select 1 from ticket_session s where s.show_id = ticket_show.id and s.status in ('PUBLISHED' , 'STOPPED')) ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}
    """)
    List<TicketShow> findPublicShows(@Param("offset") int offset , @Param("limit") int limit);

    @Update("""
    
    UPDATE ticket_show SET title = #{title}, description = #{description}, poster_url = #{posterUrl} WHERE id = #{id}
    
    """)
    int update(TicketShow show);

}
