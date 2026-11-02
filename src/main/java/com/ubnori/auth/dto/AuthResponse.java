package com.ubnori.auth.dto;

import com.ubnori.auth.token.JwtService.AccessToken;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;

/**
 * 로그인과 토큰 재발급의 응답. Access 토큰은 응답 본문으로, Refresh 토큰은 HttpOnly 쿠키로만 내려가고 본문에는 없다. 페이지를 새로고침한 클라이언트가
 * 재발급 한 번으로 로그인 상태(회원 정보 포함)를 복원할 수 있다.
 */
public record AuthResponse(
        Long userId,
        String nickname,
        AccountStatus accountStatus,
        String accessToken,
        String tokenType,
        long expiresIn) {

    public static AuthResponse of(User user, AccessToken accessToken) {
        return new AuthResponse(
                user.getId(),
                user.getNickname(),
                user.getAccountStatus(),
                accessToken.value(),
                "Bearer",
                accessToken.expiresInSeconds());
    }
}
