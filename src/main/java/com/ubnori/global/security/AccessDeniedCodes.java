package com.ubnori.global.security;

import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.exception.ErrorCode;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;

/** 접근 거부 예외에서 응답할 에러 코드를 고른다. 이유가 담겨 있으면 그 코드를, 아니면 FORBIDDEN을 쓴다. */
public final class AccessDeniedCodes {

    private AccessDeniedCodes() {}

    public static ErrorCode of(AccessDeniedException exception) {
        if (exception instanceof AuthorizationDeniedException denied
                && denied.getAuthorizationResult() instanceof DeniedDecision decision) {
            return decision.errorCode();
        }
        return CommonErrorCode.FORBIDDEN;
    }
}
