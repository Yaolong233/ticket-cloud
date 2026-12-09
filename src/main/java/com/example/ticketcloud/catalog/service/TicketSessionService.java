package com.example.ticketcloud.catalog.service;

import com.example.ticketcloud.catalog.mapper.TicketSessionMapper;
import com.example.ticketcloud.catalog.model.TicketSession;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.web.dto.UpdateTicketSessionRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    TicketSessionService(TicketSessionMapper ticketSessionMapper, TicketShowService ticketShowService) {
        this.ticketSessionMapper = ticketSessionMapper;
        this.ticketShowService = ticketShowService;
    }

    /** 查询演出下的全部场次。 */
    public List<TicketSession> findByShowId(Long showId) {
        if (ticketShowService.findById(showId) == null) {
            return null;
        }
        return ticketSessionMapper.findByShowId(showId);
    }

    /** 按编号查询并加排他锁锁定演出场次记录。 */
    public TicketSession findByIdForUpdate(Long id) {
        return ticketSessionMapper.findByIdForUpdate(id);
    }

    /** 按编号查询并加共享锁读取演出场次记录。 */
    public TicketSession findByIdForShare(Long id) {
        return ticketSessionMapper.findByIdForShare(id);
    }

    /** 根据编号查询演出场次。 */
    public TicketSession findById(Long id) {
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
        session.setStartTime(LocalDateTime.ofInstant(startTime, ZoneOffset.UTC));
        session.setSaleStartTime(LocalDateTime.ofInstant(saleStartTime, ZoneOffset.UTC));
        session.setSaleEndTime(LocalDateTime.ofInstant(saleEndTime, ZoneOffset.UTC));
        session.setMaxBuyLimit(maxBuyLimit);
        session.setStatus("DRAFT");

        int affectedRows = ticketSessionMapper.insert(session);

        if (affectedRows != 1) {
            throw new IllegalStateException("创建场次失败，插入行数不符合预期");
        }
        return session;
    }

    /** 将草稿场次更新为已发布。 */
    public int publishDraft(Long sessionId) {
        return ticketSessionMapper.publishDraft(sessionId);
    }

    /** 将已发布场次改为停售。 */
    public int stopSale(Long id) {
        return ticketSessionMapper.stopSale(id);
    }

    /** 查询演出下已发布或已停售的场次。 */
    public List<TicketSession> findPublicByShowId(Long showId) {
        if (ticketShowService.findById(showId) == null) {
            return null;
        }
        return ticketSessionMapper.findPublicByShowId(showId);
    }

    @Transactional
    public TicketSession updateDraft(Long id, UpdateTicketSessionRequest request) {
        if (!request.isMaxBuyLimitPresent()
                && !request.isSaleEndTimePresent()
                && !request.isSaleStartTimePresent()
                && !request.isStartTimePresent()
                && !request.isVenueNamePresent()) {
            throw new IllegalArgumentException("至少需要提供一个更新字段");
        }
        TicketSession existing = ticketSessionMapper.findByIdForUpdate(id);
        if (existing == null) {
            return null;
        }
        if (!"DRAFT".equals(existing.getStatus())) {
            throw new BusinessConflictException("只有草稿场次可以修改", ErrorCode.STATE_CONFLICT);
        }
        // 1. 合并并校验场馆名称
        if (request.isVenueNamePresent()) {
            String venueName = request.getVenueName();
            if (venueName == null || venueName.isBlank() || venueName.length() > 200) {
                throw new IllegalArgumentException("场馆名称不能为空且长度不能超过200");
            }
            existing.setVenueName(venueName);
        }

        // 2. 合并并校验开演时间
        if (request.isStartTimePresent()) {
            if (request.getStartTime() == null) {
                throw new IllegalArgumentException("开演时间不能为空");
            }
            existing.setStartTime(LocalDateTime.ofInstant(request.getStartTime(), ZoneOffset.UTC));
        }

        // 3. 合并并校验开售时间
        if (request.isSaleStartTimePresent()) {
            if (request.getSaleStartTime() == null) {
                throw new IllegalArgumentException("售票开始时间不能为空");
            }
            existing.setSaleStartTime(LocalDateTime.ofInstant(request.getSaleStartTime(), ZoneOffset.UTC));
        }

        // 4. 合并并校验停售时间
        if (request.isSaleEndTimePresent()) {
            if (request.getSaleEndTime() == null) {
                throw new IllegalArgumentException("售票结束时间不能为空");
            }
            existing.setSaleEndTime(LocalDateTime.ofInstant(request.getSaleEndTime(), ZoneOffset.UTC));
        }

        // 5. 合并并校验每人限购数量
        if (request.isMaxBuyLimitPresent()) {
            Integer maxBuyLimit = request.getMaxBuyLimit();
            if (maxBuyLimit == null || maxBuyLimit <= 0) {
                throw new IllegalArgumentException("限购数量必须为正整数");
            }
            existing.setMaxBuyLimit(maxBuyLimit);
        }

        // 6. 基于合并后的完整时间窗口统一校验先后关系（saleStartTime < saleEndTime <= startTime）
        if (!existing.getSaleStartTime().isBefore(existing.getSaleEndTime())) {
            throw new IllegalArgumentException("售票开始时间必须早于售票结束时间");
        }
        if (existing.getSaleEndTime().isAfter(existing.getStartTime())) {
            throw new IllegalArgumentException("售票结束时间不能晚于开演时间");
        }

        int rows = ticketSessionMapper.updateDraft(existing);
        if (rows != 1) {
            throw new IllegalStateException("修改草稿场次失败，更新行数不符合预期");
        }
        return existing;
    }
}
