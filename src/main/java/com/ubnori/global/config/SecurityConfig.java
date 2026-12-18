package com.ubnori.global.config;

import com.ubnori.global.security.AccountAccess;
import com.ubnori.global.security.AccountAuthenticationConverter;
import com.ubnori.global.security.RestAccessDeniedHandler;
import com.ubnori.global.security.RestAuthenticationEntryPoint;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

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

    /**
     * 로그인 전 화면(랜딩, 온보딩의 학교 검색)이 부르는 조회 API, 그리고 웹소켓 접속. GET으로만 열려 있다. 브라우저는 웹소켓을 시작할 때 헤더(토큰)를 보낼 수
     * 없으므로 접속 자체는 열어 두고, 진짜 인증은 STOMP CONNECT 프레임에서 한다(realtime 패키지).
     */
    private static final String[] PUBLIC_GET_PATHS = {
        "/api/universities", "/api/universities/*/symbol", "/ws"
    };

    /** 인증을 받는 과정에서 필요한 API와 탈퇴. 정지된 계정만 아니면 로그인한 모두가 쓸 수 있다. */
    private static final String[] ONBOARDING_PATHS = {
        "/api/verifications/**", "/api/consents/**", "/api/auth/withdraw"
    };

    private final AccountAuthenticationConverter accountAuthenticationConverter;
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
                // CorsConfig의 설정을 쓴다. 인증 검사보다 먼저 적용되어 사전 요청(OPTIONS)은 인증 없이 통과한다.
                .cors(Customizer.withDefaults())
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(PUBLIC_PATHS)
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST, PUBLIC_AUTH_PATHS)
                                        .permitAll()
                                        .requestMatchers(HttpMethod.GET, PUBLIC_GET_PATHS)
                                        .permitAll()
                                        // 관리자 2단계 인증 등록·확인: 2단계 인증을 마치기 전의 관리자가 써야 하는 API
                                        .requestMatchers("/api/auth/mfa/**")
                                        .access(AccountAccess.adminSetup())
                                        .requestMatchers("/api/admin/**")
                                        .access(AccountAccess.admin())
                                        // 온보딩: 학적 인증 전·심사 중·반려 상태에서도 써야 하는 API
                                        .requestMatchers(ONBOARDING_PATHS)
                                        .access(AccountAccess.signedIn())
                                        // 그 밖의 모든 API(게임, 랭킹 등)는 인증을 마친 회원만. 새 API는 기본적으로 여기에 걸린다.
                                        .anyRequest()
                                        .access(AccountAccess.active()))
                .oauth2ResourceServer(
                        oauth2 ->
                                oauth2.bearerTokenResolver(bearerTokenResolver())
                                        .jwt(
                                                jwt ->
                                                        jwt.jwtAuthenticationConverter(
                                                                accountAuthenticationConverter))
                                        .authenticationEntryPoint(authenticationEntryPoint)
                                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(
                        e ->
                                e.authenticationEntryPoint(authenticationEntryPoint)
                                        .accessDeniedHandler(accessDeniedHandler))
                .build();
    }

    /**
     * 로그인 없이 부르는 API에서는 Authorization 헤더를 읽지 않는다. 만료된 토큰을 들고 있는 클라이언트가 로그인·재발급이나 학교 목록 조회를 했을 때 토큰
     * 검증 실패로 401을 받으면 안 되기 때문이다.
     */
    private BearerTokenResolver bearerTokenResolver() {
        Set<String> publicPostPaths = Set.of(PUBLIC_AUTH_PATHS);
        // GET 쪽은 경로에 *가 있어서, 위의 인가 규칙과 같은 방식(경로 패턴)으로 맞춰 본다.
        List<RequestMatcher> publicGets =
                Arrays.stream(PUBLIC_GET_PATHS)
                        .<RequestMatcher>map(
                                p ->
                                        PathPatternRequestMatcher.withDefaults()
                                                .matcher(HttpMethod.GET, p))
                        .toList();
        DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
        return request -> {
            String path = request.getRequestURI();
            boolean isPublic =
                    (HttpMethod.POST.matches(request.getMethod()) && publicPostPaths.contains(path))
                            || publicGets.stream().anyMatch(m -> m.matches(request));
            return isPublic ? null : delegate.resolve(request);
        };
    }
}
