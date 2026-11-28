package com.example.ticketcloud.common.exception;


/** 表示请求与当前业务状态冲突。 */
public class BusinessConflictException extends RuntimeException {

    /** 根据冲突原因创建业务异常。 */
    private final ErrorCode errorCode;

    public BusinessConflictException(String message) {
        super(message);
        this.errorCode = ErrorCode.STATE_CONFLICT;
    }
    
    public BusinessConflictException(String message, ErrorCode errorCode) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}