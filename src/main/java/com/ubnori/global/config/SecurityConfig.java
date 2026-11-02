package com.ubnori.global.config;

import com.ubnori.auth.token.JwtService;
import com.ubnori.global.security.RestAccessDeniedHandler;
import com.ubnori.global.security.RestAuthenticationEntryPoint;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 보안 설정. 요청의 {@code Authorization: Bearer <Access 토큰>}을 검증해 로그인 여부를 판단한다. 계정 상태별 접근 제어(#9)에서 이 설정에
 * 규칙을 더한다.
 */
@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] PUBLIC_PATHS = {
        "/actuator/health/**",
        "/actuator/info",
        "/v3/api-docs/**",
        "/swagger-ui.html",
        "/swagger-ui/**"
    };

    /** 로그인 전에 부르는 인증 API. POST로만 열려 있다. */
    private static final String[] PUBLIC_AUTH_PATHS = {
        "/api/auth/signup", "/api/auth/login", "/api/auth/refresh", "/api/auth/logout"
    };

    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;

    /** 비밀번호는 BCrypt로 해시해 저장한다. 해시는 60자라 password_hash(100자) 컬럼에 들어간다. */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) {
        return http
                // 세션·쿠키로 인증하지 않는 토큰 기반 API라서 CSRF 보호는 끈다.
                // Refresh 쿠키는 SameSite=Strict에 /api/auth 경로로만 보내고, 그 쿠키로 하는 일은 토큰 재발급과 로그아웃뿐이다.
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(PUBLIC_PATHS)
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST, PUBLIC_AUTH_PATHS)
                                        .permitAll()
                                        .anyRequest()
                                        .authenticated())
                .oauth2ResourceServer(
                        oauth2 ->
                                oauth2.bearerTokenResolver(bearerTokenResolver())
                                        .jwt(
                                                jwt ->
                                                        jwt.jwtAuthenticationConverter(
                                                                jwtAuthenticationConverter()))
                                        .authenticationEntryPoint(authenticationEntryPoint)
                                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(
                        e ->
                                e.authenticationEntryPoint(authenticationEntryPoint)
                                        .accessDeniedHandler(accessDeniedHandler))
                .build();
    }

    /**
     * 로그인 전 인증 API에서는 Authorization 헤더를 읽지 않는다. 만료된 토큰을 들고 있는 클라이언트가 로그인이나 재발급을 요청했을 때 토큰 검증 실패로
     * 401을 받으면 다시 로그인할 방법이 없어지기 때문이다.
     */
    private BearerTokenResolver bearerTokenResolver() {
        Set<String> publicAuthPaths = Set.of(PUBLIC_AUTH_PATHS);
        DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
        return request ->
                HttpMethod.POST.matches(request.getMethod())
                                && publicAuthPaths.contains(request.getRequestURI())
                        ? null
                        : delegate.resolve(request);
    }

    /** 토큰의 role 클레임(USER, ADMIN)을 ROLE_USER, ROLE_ADMIN 권한으로 바꾼다. 토큰의 sub(회원 ID)가 사용자 이름이 된다. */
    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(JwtService.ROLE_CLAIM);
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
