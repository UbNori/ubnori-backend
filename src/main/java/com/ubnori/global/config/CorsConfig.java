package com.ubnori.global.config;

import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * 프런트(다른 출처)가 /api/** 를 부를 수 있게 한다. {@code SecurityConfig}가 이 설정을 보안 필터 앞쪽에서 적용하므로, 로그인 전에 브라우저가 먼저
 * 보내는 사전 요청(OPTIONS)도 인증 없이 통과하고, 401·403 응답에도 CORS 헤더가 붙어 프런트가 오류 본문을 읽을 수 있다.
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(CorsProperties.class)
public class CorsConfig {

    @Bean
    CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        if (properties.allowedOrigins().isEmpty()) {
            log.warn("허용된 CORS 출처가 없습니다. 브라우저의 다른 출처 요청은 모두 막힙니다. CORS_ALLOWED_ORIGINS를 확인하세요.");
        }
        CorsConfiguration configuration = new CorsConfiguration();
        // 와일드카드 패턴이 아니라 정확히 일치하는 출처만 허용한다.
        configuration.setAllowedOrigins(properties.allowedOrigins());
        configuration.setAllowedMethods(
                List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Request-Id"));
        configuration.setExposedHeaders(List.of("X-Request-Id"));
        // Refresh 쿠키를 주고받는다. 프런트는 credentials: 'include'로 요청해야 한다.
        configuration.setAllowCredentials(true);
        // 브라우저가 사전 요청 결과를 1시간 동안 기억해 요청 수를 줄인다.
        configuration.setMaxAge(Duration.ofHours(1));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}
