package com.example.ticketcloud.web;

import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.UserQueryService;
import com.example.ticketcloud.waitlist.model.TicketWaitlist;
import com.example.ticketcloud.waitlist.service.WaitlistPlacementResult;
import com.example.ticketcloud.waitlist.service.WaitlistService;
import com.example.ticketcloud.web.dto.CreateWaitlistRequest;
import com.example.ticketcloud.web.dto.PageResponse;
import com.example.ticketcloud.web.dto.WaitlistResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** 处理候补申请、本人候补列表查询与主动取消（API-24 ~ API-26）。 */
@RestController
public class WaitlistController {

    private final WaitlistService waitlistService;
    private final UserQueryService userQueryService;

    public WaitlistController(WaitlistService waitlistService, UserQueryService userQueryService) {
        this.waitlistService = waitlistService;
        this.userQueryService = userQueryService;
    }

    private AppUser requireUser(Authentication authentication) {
        if (authentication == null) {
            throw new BusinessConflictException("请先登录", ErrorCode.AUTH_REQUIRED);
        }
        AppUser user = userQueryService.findByUsername(authentication.getName());
        if (user == null) {
            throw new BusinessConflictException("请先登录", ErrorCode.AUTH_REQUIRED);
        }
        return user;
    }

    private WaitlistResponse toResponse(TicketWaitlist w) {
        return new WaitlistResponse(
                w.getId().toString(),
                w.getSessionId().toString(),
                w.getZoneCode(),
                w.getNeedCount(),
                w.getStatus(),
                w.getTerminalReason(),
                w.getFulfilledOrderId() != null ? w.getFulfilledOrderId().toString() : null,
                w.getExpireTime() != null ? w.getExpireTime().toInstant(ZoneOffset.UTC) : null,
                w.getCreatedAt() != null ? w.getCreatedAt().toInstant(ZoneOffset.UTC) : null
        );
    }

    /** 提交候补申请（API-24）：新建返回 201，幂等重试返回 200。 */
    @PostMapping("/api/v1/waitlists")
    public ResponseEntity<WaitlistResponse> applyWaitlist(
            Authentication authentication,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateWaitlistRequest request) {
        AppUser user = requireUser(authentication);
        Long sessionId = Long.parseLong(request.getSessionId());
        WaitlistPlacementResult result = waitlistService.apply(
                user.getId(), sessionId, request.getZoneCode(), request.getNeedCount(), idempotencyKey);
        if (result == null) {
            throw new ResourceNotFoundException(ErrorCode.SESSION_NOT_FOUND, "场次不存在");
        }
        WaitlistResponse response = toResponse(result.waitlist());
        return result.created()
                ? ResponseEntity.status(HttpStatus.CREATED).body(response)
                : ResponseEntity.ok(response);
    }

    /** 分页查询本人候补列表（API-25）。 */
    @GetMapping("/api/v1/waitlists")
    public ResponseEntity<PageResponse<WaitlistResponse>> listMyWaitlists(
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            Authentication authentication) {
        if (page < 1 || size < 1 || size > 100) {
            throw new IllegalArgumentException("分页参数不合法");
        }
        AppUser user = requireUser(authentication);
        int offset = (page - 1) * size;
        long total = waitlistService.countByUserId(user.getId());
        List<TicketWaitlist> items = waitlistService.findPageByUserId(user.getId(), offset, size);
        List<WaitlistResponse> responses = new ArrayList<>(items.size());
        for (TicketWaitlist item : items) {
            responses.add(toResponse(item));
        }
        return ResponseEntity.ok(new PageResponse<>(responses, page, size, total));
    }

    /** 本人撤销等待中的候补申请（API-26）。 */
    @PostMapping("/api/v1/waitlists/{id}/cancel")
    public ResponseEntity<WaitlistResponse> cancelWaitlist(
            @PathVariable("id") Long id,
            Authentication authentication) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("候补 ID 必须为正整数");
        }
        AppUser user = requireUser(authentication);
        TicketWaitlist cancelled = waitlistService.cancel(id, user.getId());
        if (cancelled == null) {
            throw new ResourceNotFoundException(ErrorCode.WAITLIST_NOT_FOUND, "候补记录不存在");
        }
        return ResponseEntity.ok(toResponse(cancelled));
    }
}
