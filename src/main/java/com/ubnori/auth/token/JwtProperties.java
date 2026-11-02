package com.ubnori.auth.token;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** JWT와 Refresh 쿠키 설정. 서명 키는 환경변수로만 받고 코드에 두지 않는다. */
@Validated
@ConfigurationProperties("ubnori.jwt")
public record JwtProperties(
        @NotBlank @DefaultValue("ubnori") String issuer,
        @NotNull @DefaultValue("30m") Duration accessTokenTtl,
        @NotNull @DefaultValue("14d") Duration refreshTokenTtl,
        String secret,
        @DefaultValue("true") boolean cookieSecure) {

    /** HS256은 256비트(32바이트) 이상의 키가 필요하다. */
    private static final int MIN_SECRET_BYTES = 32;

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "ubnori.jwt.secret(환경변수 JWT_SECRET)은 " + MIN_SECRET_BYTES + "바이트 이상이어야 합니다.");
        }
    }
}
