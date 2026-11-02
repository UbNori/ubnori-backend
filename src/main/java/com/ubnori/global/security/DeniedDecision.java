package com.ubnori.global.security;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.security.authorization.AuthorizationDecision;

/** 접근을 거부하면서 이유(에러 코드)를 함께 담는다. 거부 응답 처리기가 이 코드로 응답한다. */
public class DeniedDecision extends AuthorizationDecision {

    private final ErrorCode errorCode;

    public DeniedDecision(ErrorCode errorCode) {
        super(false);
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}
