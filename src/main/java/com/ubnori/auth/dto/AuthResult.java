package com.ubnori.auth.dto;

/** 서비스가 컨트롤러에 넘기는 결과. 본문으로 내릴 응답과, 쿠키에 담을 Refresh 토큰 원문을 함께 담는다. */
public record AuthResult(AuthResponse response, String refreshToken) {

    /** 로그에 실수로 찍혀도 토큰이 새지 않게 가린다. */
    @Override
    public String toString() {
        return "AuthResult[userId=" + response.userId() + ", tokens=***]";
    }
}
