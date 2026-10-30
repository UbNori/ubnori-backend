package com.ubnori.global.exception;

import lombok.Getter;

/** 예상 가능한 업무 오류. 전역 예외 처리기가 에러 코드의 HTTP 상태와 공통 응답으로 바꿔 준다. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.message());
        this.errorCode = errorCode;
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
