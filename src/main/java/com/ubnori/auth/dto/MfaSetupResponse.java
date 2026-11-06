package com.ubnori.auth.dto;

/**
 * 2단계 인증 등록 정보. 프런트는 {@code otpauthUri}를 QR로 그려 보여 주고, QR을 못 읽는 기기를 위해 {@code secret}도 보여 준다. 등록을
 * 마치면(코드 확인) 다시 볼 수 없다.
 *
 * @param secret 인증 앱에 직접 입력할 비밀키(Base32)
 * @param otpauthUri 인증 앱이 QR로 읽는 등록 주소
 */
public record MfaSetupResponse(String secret, String otpauthUri) {}
