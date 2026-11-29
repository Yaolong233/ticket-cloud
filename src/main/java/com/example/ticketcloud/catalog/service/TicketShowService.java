package com.example.ticketcloud.catalog.service;

import com.example.ticketcloud.catalog.mapper.TicketShowMapper;
import com.example.ticketcloud.catalog.model.TicketShow;
import com.example.ticketcloud.web.dto.UpdateTicketShowRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    @Transactional
    public TicketShow update(Long id , UpdateTicketShowRequest request){
        if(!request.isDescriptionPresent() && !request.isPosterUrlPresent() && !request.isTitlePresent()){
            throw new IllegalArgumentException("至少需要提供一个更新字段");
        }
        TicketShow existing = ticketShowMapper.findById(id);
        if(existing == null){
            return null;
        }
        // 1. 如果前端传了 title 字段（必填字段：不能设为 null，也不能是空字符串，长度 <= 200）
        if (request.isTitlePresent()) {
            String newTitle = request.getTitle();
            if (newTitle == null || newTitle.isBlank() || newTitle.length() > 200) {
                throw new IllegalArgumentException("演出名称不能为空且长度不能超过200");
            }
            existing.setTitle(newTitle);
        }

// 2. 如果前端传了 description 字段（可空字段：允许传 null 清空，如果不为 null 则检查长度）
        if (request.isDescriptionPresent()) {
            String newDesc = request.getDescription();
            if (newDesc != null && newDesc.length() > 65535) { // MySQL TEXT 容量上限
                throw new IllegalArgumentException("演出介绍长度超出限制");
            }
            existing.setDescription(newDesc);
        }

// 3. 如果前端传了 posterUrl 字段（可空字段：允许传 null 清空，如果不为 null 则长度 <= 1024）
        if (request.isPosterUrlPresent()) {
            String newPoster = request.getPosterUrl();
            if (newPoster != null && (newPoster.isBlank() || newPoster.length() > 1024)) {
                throw new IllegalArgumentException("海报地址不能为空白字符且长度不能超过1024");
            }
            existing.setPosterUrl(newPoster);
        }
        int rows = ticketShowMapper.update(existing);
        if(rows != 1){
            throw new IllegalStateException("数据库修改状态不对");
        }
        return existing;
    }
}
