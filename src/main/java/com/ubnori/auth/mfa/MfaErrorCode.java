package com.ubnori.auth.mfa;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum MfaErrorCode implements ErrorCode {
    /** 관리자인데 2단계 인증을 아직 등록하지 않았다. 등록(setup → enable)을 먼저 해야 한다. */
    MFA_SETUP_REQUIRED(HttpStatus.FORBIDDEN, "관리자는 2단계 인증을 먼저 등록해야 합니다."),
    /** 등록은 했지만 이 로그인에서 코드를 아직 입력하지 않았거나(또는 유효 시간이 지났다). */
    MFA_REQUIRED(HttpStatus.FORBIDDEN, "2단계 인증 코드를 입력해 주세요."),
    INVALID_MFA_CODE(HttpStatus.BAD_REQUEST, "인증 코드가 올바르지 않습니다."),
    /** 코드를 여러 번 틀려 잠시 잠겼다. */
    MFA_LOCKED(HttpStatus.TOO_MANY_REQUESTS, "인증 코드를 너무 많이 틀렸습니다. 잠시 후 다시 시도해 주세요."),
    MFA_ALREADY_ENABLED(HttpStatus.CONFLICT, "이미 2단계 인증을 등록했습니다."),
    /** 등록을 시작하지 않았다(setup을 먼저 해야 한다). */
    MFA_NOT_SET_UP(HttpStatus.CONFLICT, "2단계 인증 등록을 먼저 시작해 주세요.");

    private final HttpStatus status;
    private final String message;

    MfaErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String message() {
        return message;
    }
}
