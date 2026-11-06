package com.example.ticketcloud.catalog.service;

import com.example.ticketcloud.catalog.mapper.TicketShowMapper;
import com.example.ticketcloud.catalog.model.TicketShow;
import org.springframework.stereotype.Service;


@Service
public class TicketShowService {
    private final TicketShowMapper ticketShowMapper;
    public TicketShowService(
            TicketShowMapper ticketShowMapper
    ) {
        this.ticketShowMapper = ticketShowMapper;
    }
    public TicketShow findById(Long id){
        return ticketShowMapper.findById(id);
    }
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
}
