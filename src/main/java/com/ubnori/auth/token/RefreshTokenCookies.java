package com.ubnori.auth.token;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Refresh 토큰을 담는 쿠키. HttpOnly라서 자바스크립트가 읽을 수 없고(XSS로 탈취 불가), SameSite=Strict라서 다른 사이트에서 보낸 요청에는 실리지
 * 않으며, 경로를 /api/auth로 좁혀 다른 API 요청에는 붙지 않는다.
 */
@Component
public class RefreshTokenCookies {

    public static final String NAME = "refresh_token";
    private static final String PATH = "/api/auth";

    private final JwtProperties properties;

    public RefreshTokenCookies(JwtProperties properties) {
        this.properties = properties;
    }

    public ResponseCookie issue(String token) {
        return base(token).maxAge(properties.refreshTokenTtl()).build();
    }

    public ResponseCookie clear() {
        return base("").maxAge(0).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Strict")
                .path(PATH);
    }
}
