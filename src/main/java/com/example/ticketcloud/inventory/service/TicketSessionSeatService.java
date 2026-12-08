package com.example.ticketcloud.inventory.service;

import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.inventory.mapper.TicketSessionSeatMapper;
import com.example.ticketcloud.inventory.model.TicketSessionSeat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/** 提供场次座位相关的业务操作。 */
@Service
public class TicketSessionSeatService {
    private final TicketSessionSeatMapper ticketSessionSeatMapper;

    /** 注入TicketSessionSeatService执行业务所需的依赖。 */
    TicketSessionSeatService(TicketSessionSeatMapper mapper) {
        this.ticketSessionSeatMapper = mapper;
    }

    /** 初始化指定场次的座位布局。 */
    public int initialize(Long sessionId, List<TicketSessionSeat> seats) {
        if (ticketSessionSeatMapper.countBySessionId(sessionId) > 0) {
            throw new BusinessConflictException("该场次已经初始化过座位", ErrorCode.LAYOUT_CONFLICT);
        }
        int i = 0;
        for (TicketSessionSeat seat : seats) {
            seat.setZoneCode(seat.getZoneCode().trim().toUpperCase(Locale.ROOT));
            seat.setSessionId(sessionId);
            seat.setSeatOffset(i);
            seat.setStatus("AVAILABLE");
            seat.setCurrentOrderId(null);
            seat.setHoldUntil(null);
            if (ticketSessionSeatMapper.insert(seat) != 1) {
                throw new IllegalStateException("初始化座位失败，插入行数不符合预期");
            }
            i++;
        }
        return seats.size();
    }

    /** 按场次编号查询座位列表。 */
    public List<TicketSessionSeat> findBySessionId(Long sessionId) {
        return ticketSessionSeatMapper.findBySessionId(sessionId);
    }

    /** 按场次和区域查询按物理位置排好序的座位列表。 */
    public List<TicketSessionSeat> findBySessionIdAndZoneCodeOrdered(Long sessionId, String zoneCode) {
        String normalizedZone = normalizeZoneCode(zoneCode);
        return ticketSessionSeatMapper.findBySessionIdAndZoneCodeOrdered(sessionId, normalizedZone);
    }

    /** 检查指定场次内是否存在目标区域。 */
    public boolean existsZoneInSession(Long sessionId, String zoneCode) {
        String normalizedZone = normalizeZoneCode(zoneCode);
        return ticketSessionSeatMapper.countBySessionIdAndZoneCode(sessionId, normalizedZone) > 0;
    }

    private String normalizeZoneCode(String zoneCode) {
        if (zoneCode == null || zoneCode.trim().isEmpty()) {
            throw new IllegalArgumentException("区域编码不能为空");
        }
        return zoneCode.trim().toUpperCase(Locale.ROOT);
    }

    /** 检查指定场次是否已有座位。 */
    public boolean hasSeats(Long sessionId) {
        return ticketSessionSeatMapper.countBySessionId(sessionId) > 0;
    }

    /** 按编号查询并锁定场次座位记录。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TicketSessionSeat findByIdForUpdate(Long id) {
        return ticketSessionSeatMapper.findByIdForUpdate(id);
    }

    /** 将空闲座位关联到待支付订单并记录占用期限。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAvailableSeat(Long id, Long orderId, LocalDateTime holdUntil) {
        if (id == null || orderId == null || holdUntil == null) {
            throw new IllegalArgumentException("座位ID、订单ID和占用截止时间不能为空");
        }
        int rows = ticketSessionSeatMapper.holdAvailableSeat(id, orderId, holdUntil);
        if (rows == 0) {
            throw new BusinessConflictException("座位不存在或已不可购买", ErrorCode.SEAT_UNAVAILABLE);
        } else if (rows != 1) {
            throw new IllegalStateException("占用座位失败，更新行数异常");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseHeldSeatsByOrder(Long sessionId, Long orderId, int expectedCount) {
        if (sessionId == null || orderId == null || expectedCount <= 0) {
            throw new IllegalArgumentException("场次ID和订单ID不能为空，预期释放数量必须大于0");
        }
        int rows = ticketSessionSeatMapper.releaseHeldSeatsByOrder(sessionId, orderId);
        if (rows != expectedCount) {
            throw new IllegalStateException("释放座位数量与订单座位数量不一致");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markHeldSeatsSoldByOrder(Long sessionId, Long orderId, int expectedCount) {
        if (sessionId == null || orderId == null || expectedCount <= 0) {
            throw new IllegalArgumentException("场次ID和订单ID不能为空，预期支付数量必须大于0");
        }
        int rows = ticketSessionSeatMapper.markHeldSeatsSoldByOrder(sessionId, orderId);
        if (rows != expectedCount) {
            throw new IllegalStateException("支付座位数量与订单座位数量不一致");
        }
    }
}
