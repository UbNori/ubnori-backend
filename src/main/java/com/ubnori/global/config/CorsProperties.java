package com.ubnori.global.config;

import java.util.List;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 브라우저에서 이 API를 부를 수 있는 프런트 출처(origin). 출처는 {@code https://app.example.com}처럼 스킴, 호스트, 포트까지다(경로·끝
 * 슬래시 없음).
 *
 * <p>쿠키(Refresh 토큰)를 주고받으려면 와일드카드를 쓸 수 없고 출처를 정확히 나열해야 한다. 와일드카드나 형식이 틀린 값은 서버가 시작될 때 거부한다. 목록이 비어
 * 있으면 다른 출처의 브라우저 요청은 모두 막힌다.
 */
@ConfigurationProperties("ubnori.cors")
public record CorsProperties(List<String> allowedOrigins) {

    private static final Pattern ORIGIN = Pattern.compile("^https?://[A-Za-z0-9.-]+(:\\d{1,5})?$");

    public CorsProperties {
        allowedOrigins =
                allowedOrigins == null
                        ? List.of()
                        : allowedOrigins.stream()
                                .map(String::strip)
                                .filter(o -> !o.isEmpty())
                                .toList();
        for (String origin : allowedOrigins) {
            if (!ORIGIN.matcher(origin).matches()) {
                throw new IllegalArgumentException(
                        "ubnori.cors.allowed-origins(환경변수 CORS_ALLOWED_ORIGINS)의 값이 올바르지 않습니다: '"
                                + origin
                                + "'. 와일드카드(*)나 경로 없이 https://app.example.com 형식으로 적어 주세요.");
            }
        }
    }
}
