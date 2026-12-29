package com.ubnori.auth;

import com.ubnori.global.exception.BusinessException;

/**
 * 회원을 조회하는 동안 같은 Refresh 토큰이 다른 요청(다른 탭, 로그아웃, 2단계 인증)에 먼저 쓰였다. 그 요청이 새 쿠키를 내려 줬을 수 있으므로, 이 오류의 응답은
 * 쿠키를 지우지 않는다.
 */
class RefreshRaceLostException extends BusinessException {

    RefreshRaceLostException() {
        super(AuthErrorCode.INVALID_REFRESH_TOKEN);
    }
}
