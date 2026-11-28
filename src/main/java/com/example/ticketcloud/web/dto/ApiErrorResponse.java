package com.example.ticketcloud.web.dto;

/** 统一 REST 错误响应信封。 */
public record ApiErrorResponse(
        ErrorDetail error,
        String requestId
) {
    /** 内部嵌套的 error 对象：包含业务错误码和人类可读提示。 */
    public record ErrorDetail(
            String code,
            String message
    ) {
    }

    /** 快捷构造静态工厂方法。 */
    public static ApiErrorResponse of(String code, String message, String requestId) {
        return new ApiErrorResponse(new ErrorDetail(code, message), requestId);
    }
}