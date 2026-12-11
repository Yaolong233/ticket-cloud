package com.example.ticketcloud.web;

import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.exception.ResourceNotFoundException;
import com.example.ticketcloud.web.dto.ApiErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.UUID;

/** 全局 REST 异常处理器，统一输出符合接口契约的错误信封并脱敏内部异常。 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    public static String generateRequestId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private ResponseEntity<ApiErrorResponse> buildResponse(ErrorCode errorCode, String message, String requestId) {
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiErrorResponse.of(errorCode.getCode(), message, requestId));
    }

    @ExceptionHandler(BusinessConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleBusinessConflict(BusinessConflictException ex) {
        ErrorCode code = ex.getErrorCode() != null ? ex.getErrorCode() : ErrorCode.STATE_CONFLICT;
        return buildResponse(code, ex.getMessage(), generateRequestId());
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleResourceNotFound(ResourceNotFoundException ex) {
        ErrorCode code = ex.getErrorCode() != null ? ex.getErrorCode() : ErrorCode.ORDER_NOT_FOUND;
        return buildResponse(code, ex.getMessage(), generateRequestId());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationException(MethodArgumentNotValidException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String message = (fieldError != null && fieldError.getDefaultMessage() != null)
                ? fieldError.getDefaultMessage()
                : "请求参数校验失败";
        return buildResponse(ErrorCode.INVALID_ARGUMENT, message, generateRequestId());
    }

    @ExceptionHandler({
            IllegalArgumentException.class,
            MethodArgumentTypeMismatchException.class,
            MissingRequestHeaderException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<ApiErrorResponse> handleBadRequest(Exception ex) {
        String message;
        if (ex instanceof IllegalArgumentException) {
            message = ex.getMessage() != null ? ex.getMessage() : "请求参数不合法";
        } else if (ex instanceof MissingRequestHeaderException headerEx) {
            message = "缺少必填请求头: " + headerEx.getHeaderName();
        } else if (ex instanceof MethodArgumentTypeMismatchException) {
            message = "路径或查询参数格式不正确";
        } else {
            message = "请求体格式不正确或参数缺失";
        }
        return buildResponse(ErrorCode.INVALID_ARGUMENT, message, generateRequestId());
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateKey(DuplicateKeyException ex) {
        return buildResponse(ErrorCode.DUPLICATE_SEAT_POSITION, "座位编号或位置重复，请检查提交的座位列表", generateRequestId());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiErrorResponse> handleResponseStatus(ResponseStatusException ex) {
        String requestId = generateRequestId();
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String reason = ex.getReason() != null ? ex.getReason() : "请求处理失败";
        String code = switch (status) {
            case BAD_REQUEST -> ErrorCode.INVALID_ARGUMENT.getCode();
            case UNAUTHORIZED -> ErrorCode.AUTH_REQUIRED.getCode();
            case FORBIDDEN -> ErrorCode.ADMIN_REQUIRED.getCode();
            case NOT_FOUND -> "NOT_FOUND";
            case CONFLICT -> ErrorCode.STATE_CONFLICT.getCode();
            case TOO_MANY_REQUESTS -> ErrorCode.RATE_LIMITED.getCode();
            case SERVICE_UNAVAILABLE -> ErrorCode.TEMPORARILY_UNAVAILABLE.getCode();
            default -> ErrorCode.INTERNAL_ERROR.getCode();
        };
        return ResponseEntity.status(status).body(ApiErrorResponse.of(code, reason, requestId));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiErrorResponse> handleNotFound(Exception ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of("NOT_FOUND", "接口或资源不存在", generateRequestId()));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiErrorResponse.of("METHOD_NOT_ALLOWED", "不支持的请求方法", generateRequestId()));
    }

    @ExceptionHandler(DegradeException.class)
    public ResponseEntity<ApiErrorResponse> handleSentinelDegrade(DegradeException ex) {
        return buildResponse(ErrorCode.TEMPORARILY_UNAVAILABLE, "服务熔断降级中，请稍后重试", generateRequestId());
    }

    @ExceptionHandler({FlowException.class, BlockException.class})
    public ResponseEntity<ApiErrorResponse> handleSentinelFlow(BlockException ex) {
        return buildResponse(ErrorCode.RATE_LIMITED, "请求过于频繁，请稍后重试", generateRequestId());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpectedException(Exception ex) {
        String requestId = generateRequestId();
        log.error("未捕获的系统内部异常, requestId={}", requestId, ex);
        return buildResponse(ErrorCode.INTERNAL_ERROR, "系统内部错误", requestId);
    }
}
