package com.example.ticketcloud.waitlist.service;

import com.example.ticketcloud.catalog.service.TicketSessionService;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.waitlist.mapper.TicketWaitlistMapper;
import com.example.ticketcloud.waitlist.model.TicketWaitlist;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** 候补申请、本人查询与主动取消业务服务。 */
@Service
public class WaitlistService {

    private final TicketWaitlistMapper ticketWaitlistMapper;
    private final WaitlistCreationService waitlistCreationService;
    private final TicketSessionService ticketSessionService;

    public WaitlistService(
            TicketWaitlistMapper ticketWaitlistMapper,
            WaitlistCreationService waitlistCreationService,
            TicketSessionService ticketSessionService) {
        this.ticketWaitlistMapper = ticketWaitlistMapper;
        this.waitlistCreationService = waitlistCreationService;
        this.ticketSessionService = ticketSessionService;
    }

    /** 申请候补（1~2 张连续座位），支持幂等重试与同用户同场同区唯一 WAITING 校验。 */
    public WaitlistPlacementResult apply(
            Long userId,
            Long sessionId,
            String zoneCode,
            Integer needCount,
            String idempotencyKey) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("用户 ID 必须为正整数");
        }
        if (sessionId == null || sessionId <= 0) {
            throw new IllegalArgumentException("场次 ID 必须为正整数");
        }
        String normalizedZoneCode = normalizeZoneCode(zoneCode);
        int normalizedNeedCount = normalizeNeedCount(needCount);
        String requestKey = normalizeRequestKey(idempotencyKey);
        String requestHash = createRequestHash(sessionId, normalizedZoneCode, normalizedNeedCount);

        TicketWaitlist existing = ticketWaitlistMapper.findByUserIdAndRequestKey(userId, requestKey);
        if (existing != null) {
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的候补内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new WaitlistPlacementResult(existing, false);
        }

        try {
            return waitlistCreationService.create(
                    userId, sessionId, normalizedZoneCode, normalizedNeedCount, requestKey, requestHash);
        } catch (DuplicateKeyException ex) {
            TicketWaitlist duplicate = ticketWaitlistMapper.findByUserIdAndRequestKey(userId, requestKey);
            if (duplicate == null) {
                throw ex;
            }
            if (!duplicate.getRequestHash().equals(requestHash)) {
                throw new BusinessConflictException("同一个幂等键不能用于不同的候补内容", ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return new WaitlistPlacementResult(duplicate, false);
        }
    }

    /** 本人撤销 WAITING 候补申请；已 CANCELLED 幂等返回，其他终态报 409 STATE_CONFLICT。 */
    @Transactional
    public TicketWaitlist cancel(Long waitlistId, Long userId) {
        if (waitlistId == null || waitlistId <= 0 || userId == null || userId <= 0) {
            throw new IllegalArgumentException("候补 ID 与用户 ID 必须为正整数");
        }
        TicketWaitlist snapshot = ticketWaitlistMapper.findByIdAndUserId(waitlistId, userId);
        if (snapshot == null) {
            return null;
        }
        ticketSessionService.findByIdForUpdate(snapshot.getSessionId());
        TicketWaitlist locked = ticketWaitlistMapper.findByIdAndUserIdForUpdate(waitlistId, userId);
        if (locked == null) {
            return null;
        }
        if ("CANCELLED".equals(locked.getStatus())) {
            return locked;
        }
        if (!"WAITING".equals(locked.getStatus())) {
            throw new BusinessConflictException("当前候补状态不允许取消", ErrorCode.STATE_CONFLICT);
        }
        int rows = ticketWaitlistMapper.cancelWaiting(waitlistId, "USER_CANCELLED");
        if (rows != 1) {
            throw new IllegalStateException("取消候补失败，更新行数异常");
        }
        locked.setStatus("CANCELLED");
        locked.setTerminalReason("USER_CANCELLED");
        return locked;
    }

    public long countByUserId(Long userId) {
        return ticketWaitlistMapper.countByUserId(userId);
    }

    public List<TicketWaitlist> findPageByUserId(Long userId, int offset, int limit) {
        return ticketWaitlistMapper.findPageByUserId(userId, offset, limit);
    }

    private String normalizeZoneCode(String zoneCode) {
        if (zoneCode == null) {
            throw new IllegalArgumentException("区域编码不能为空");
        }
        String normalized = zoneCode.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > 32) {
            throw new IllegalArgumentException("区域编码不能为空且长度不能超过32");
        }
        return normalized;
    }

    private int normalizeNeedCount(Integer needCount) {
        if (needCount == null || needCount < 1 || needCount > 2) {
            throw new IllegalArgumentException("候补张数必须在1到2之间");
        }
        return needCount;
    }

    private String normalizeRequestKey(String key) {
        if (key == null || !key.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            throw new IllegalArgumentException("幂等键必须是标准UUID格式");
        }
        return "user:" + key.toLowerCase(Locale.ROOT);
    }

    private String createRequestHash(Long sessionId, String normalizedZoneCode, int needCount) {
        String content = "mode=WAITLIST&sessionId=" + sessionId
                + "&zoneCode=" + normalizedZoneCode
                + "&needCount=" + needCount;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法生成候补请求摘要", e);
        }
    }
}
