package com.example.ticketcloud.common.exception;


/** 表示请求与当前业务状态冲突。 */
public class BusinessConflictException extends RuntimeException {

    /** 根据冲突原因创建业务异常。 */
    public BusinessConflictException(String message) {
        super(message);
    }
}