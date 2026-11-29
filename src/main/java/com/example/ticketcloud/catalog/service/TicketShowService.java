package com.example.ticketcloud.catalog.service;

import com.example.ticketcloud.catalog.mapper.TicketShowMapper;
import com.example.ticketcloud.catalog.model.TicketShow;
import org.springframework.stereotype.Service;

import java.util.List;


/** 提供演出项目相关的业务操作。 */
@Service
public class TicketShowService {
    private final TicketShowMapper ticketShowMapper;
    /** 注入TicketShowService执行业务所需的依赖。 */
    public TicketShowService(
            TicketShowMapper ticketShowMapper
    ) {
        this.ticketShowMapper = ticketShowMapper;
    }
    /** 根据编号查询演出项目。 */
    public TicketShow findById(Long id){
        return ticketShowMapper.findById(id);
    }
    /** 创建演出项目并返回保存结果。 */
    public TicketShow create(String title , String description , String posterUrl){
        TicketShow show = new TicketShow();
        show.setTitle(title);
        show.setDescription(description);
        show.setPosterUrl(posterUrl);
        int affectedRows = ticketShowMapper.insert(show);

        if (affectedRows != 1) {
            throw new IllegalStateException("创建演出失败，插入行数不符合预期");
        }

        return show;
    }
    public TicketShow findPublicById(long id){
        return ticketShowMapper.findPublicById(id);
    }
    public long countPublicShows(){
        return ticketShowMapper.countPublicShows();
    }

    public List<TicketShow> findPublicShows(int offset , int limit){
        return ticketShowMapper.findPublicShows(offset, limit);
    }
}
