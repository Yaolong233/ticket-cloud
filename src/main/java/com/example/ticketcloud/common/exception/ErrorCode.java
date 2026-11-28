package com.example.ticketcloud.common.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    // 1. 400 Bad Request（参数不对）
    INVALID_ARGUMENT(HttpStatus.BAD_REQUEST),
    DUPLICATE_SEAT_POSITION(HttpStatus.BAD_REQUEST),

    // 2. 401 Unauthorized（没登录或密码错）
    AUTH_REQUIRED(HttpStatus.UNAUTHORIZED),
    BAD_CREDENTIALS(HttpStatus.UNAUTHORIZED),

    // 3. 403 Forbidden（权限不够或缺少CSRF）
    ADMIN_REQUIRED(HttpStatus.FORBIDDEN),
    CSRF_INVALID(HttpStatus.FORBIDDEN),

    // 4. 404 Not Found（找不到东西）
    SHOW_NOT_FOUND(HttpStatus.NOT_FOUND),
    SESSION_NOT_FOUND(HttpStatus.NOT_FOUND),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND),
    WAITLIST_NOT_FOUND(HttpStatus.NOT_FOUND),

    // 5. 409 Conflict（业务冲突）
    USERNAME_TAKEN(HttpStatus.CONFLICT),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT),
    SALE_UNAVAILABLE(HttpStatus.CONFLICT),
    SEAT_UNAVAILABLE(HttpStatus.CONFLICT),
    QUOTA_EXCEEDED(HttpStatus.CONFLICT),
    ORDER_EXPIRED(HttpStatus.CONFLICT),
    STATE_CONFLICT(HttpStatus.CONFLICT),
    LAYOUT_CONFLICT(HttpStatus.CONFLICT),
    WAITLIST_ALREADY_ACTIVE(HttpStatus.CONFLICT),

    // 6. 429 / 500 / 503（限流与系统错误）
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
    TEMPORARILY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    CACHE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);

    // 👇 下面是每个枚举项绑定的属性和构造方法
    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        // this.name() 就是枚举项自己的名字，比如 "SEAT_UNAVAILABLE"
        return this.name();
    }
}