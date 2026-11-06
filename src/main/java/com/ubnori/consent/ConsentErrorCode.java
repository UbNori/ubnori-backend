package com.ubnori.consent;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum ConsentErrorCode implements ErrorCode {
    /** 필수 동의를 마치지 않았다. 동의 화면으로 보낸다. */
    CONSENT_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "필수 약관에 동의해 주세요."),
    /** 보낸 항목이 필수 동의 전체와 다르거나, 현재 버전이 아니다. 최신 동의 현황을 다시 불러온다. */
    INVALID_CONSENT(HttpStatus.CONFLICT, "동의 항목이 최신이 아닙니다. 화면을 새로 고쳐 주세요.");

    private final HttpStatus status;
    private final String message;

    ConsentErrorCode(HttpStatus status, String message) {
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
