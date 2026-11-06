package com.ubnori.auth.mfa;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 관리자 2단계 인증 설정. 암호화 키는 환경변수로만 받고 기본값을 두지 않는다(local만 개발용 키가 있다). 비어 있거나 길이가 틀리면 서버가 뜨지 않는다.
 *
 * @param issuer 인증 앱에 보이는 서비스 이름
 * @param encryptionKey 비밀키를 DB에 저장할 때 쓰는 AES 키. base64로 적은 32바이트
 * @param sessionTtl 코드를 입력한 뒤 관리자 API를 쓸 수 있는 시간. 지나면 코드를 다시 입력해야 한다
 * @param maxFailures 이 횟수만큼 틀리면 {@code lockDuration} 동안 잠근다
 */
@Validated
@ConfigurationProperties("ubnori.mfa")
public record MfaProperties(
        @NotBlank @DefaultValue("윱놀이") String issuer,
        String encryptionKey,
        @NotNull @DefaultValue("12h") Duration sessionTtl,
        @Min(1) @DefaultValue("5") int maxFailures,
        @NotNull @DefaultValue("15m") Duration lockDuration) {

    private static final int KEY_BYTES = 32;

    public MfaProperties {
        byte[] key = null;
        if (encryptionKey != null && !encryptionKey.isBlank()) {
            try {
                key = Base64.getDecoder().decode(encryptionKey.strip());
            } catch (IllegalArgumentException e) {
                key = null;
            }
        }
        if (key == null || key.length != KEY_BYTES) {
            throw new IllegalArgumentException(
                    "ubnori.mfa.encryption-key(환경변수 MFA_ENCRYPTION_KEY)는 base64로 적은 "
                            + KEY_BYTES
                            + "바이트여야 합니다.");
        }
    }

    byte[] keyBytes() {
        return Base64.getDecoder().decode(encryptionKey.strip());
    }
}
