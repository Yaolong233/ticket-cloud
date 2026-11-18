package com.example.ticketcloud.catalog.service;

import com.example.ticketcloud.catalog.mapper.TicketSessionMapper;
import com.example.ticketcloud.catalog.model.TicketSession;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
/** 提供演出场次相关的业务操作。 */
@Service
public class TicketSessionService {
    private final TicketSessionMapper ticketSessionMapper;
    private final TicketShowService ticketShowService;
    /** 注入TicketSessionService执行业务所需的依赖。 */
    TicketSessionService(TicketSessionMapper ticketSessionMapper , TicketShowService ticketShowService){
        this.ticketSessionMapper = ticketSessionMapper;
        this.ticketShowService = ticketShowService;
    }
    /** 查询演出下的全部场次。 */
    public List<TicketSession> findByShowId(Long showId){
        if (ticketShowService.findById(showId) == null) {
            return null;
        }
        return ticketSessionMapper.findByShowId(showId);
    }

    /** 按编号查询并锁定演出场次记录。 */
    public TicketSession findByIdForUpdate(Long id){
        return ticketSessionMapper.findByIdForUpdate(id);
    }
    /** 根据编号查询演出场次。 */
    public TicketSession findById(Long id){
        return ticketSessionMapper.findById(id);
    }
    /** 创建演出场次并返回保存结果。 */
    public TicketSession create(
            Long showId,
            String venueName,
            Instant startTime,
            Instant saleStartTime,
            Instant saleEndTime,
            Integer maxBuyLimit) {

        if (ticketShowService.findById(showId) == null) {
            return null;
        }

        if (!saleStartTime.isBefore(saleEndTime)) {
            throw new IllegalArgumentException("售票开始时间必须早于售票结束时间");
        }

        if (saleEndTime.isAfter(startTime)) {
            throw new IllegalArgumentException("售票结束时间不能晚于开演时间");
        }

        TicketSession session = new TicketSession();
        session.setShowId(showId);
        session.setVenueName(venueName);
        session.setStartTime(
                LocalDateTime.ofInstant(startTime, ZoneOffset.UTC));
        session.setSaleStartTime(
                LocalDateTime.ofInstant(saleStartTime, ZoneOffset.UTC));
        session.setSaleEndTime(
                LocalDateTime.ofInstant(saleEndTime, ZoneOffset.UTC));
        session.setMaxBuyLimit(maxBuyLimit);
        session.setStatus("DRAFT");

        int affectedRows = ticketSessionMapper.insert(session);

        if (affectedRows != 1) {
            throw new IllegalStateException("创建场次失败，插入行数不符合预期");
        }
        return session;
    }
    /** 将草稿场次更新为已发布。 */
    public int publishDraft(Long sessionId){
        return ticketSessionMapper.publishDraft(sessionId);
    }
    /** 将已发布场次改为停售。 */
    public int stopSale(Long id){
        return ticketSessionMapper.stopSale(id);
    }

    /** 查询演出下已发布或已停售的场次。 */
    public List<TicketSession> findPublicByShowId(Long showId){
        if (ticketShowService.findById(showId) == null) {
            return null;
        }
        return ticketSessionMapper.findPublicByShowId(showId);
    }
}
