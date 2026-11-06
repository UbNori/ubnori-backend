package com.ubnori.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.verification.VerificationTestSupport;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 계정 상태·역할별 접근 제어를 실제 보안 설정, MySQL로 확인한다. 세 종류의 API를 하나씩 두고 회원 조합마다 호출한다.
 *
 * <ul>
 *   <li>{@code /api/admin/**}: ACTIVE 관리자만
 *   <li>{@code /api/verifications/**}: 정지되지 않은 로그인 회원 (온보딩)
 *   <li>그 밖의 {@code /api/**}(여기서는 {@code /api/game/probe}): ACTIVE 회원만
 * </ul>
 */
@Import({TestcontainersConfiguration.class, AccessControlIntegrationTest.ProbeController.class})
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccessControlIntegrationTest {

    private static final String ADMIN_API = "/api/admin/probe";
    private static final String ONBOARDING_API = "/api/verifications/probe";
    private static final String GAME_API = "/api/game/probe";

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired JwtEncoder jwtEncoder;

    @RestController
    static class ProbeController {
        @GetMapping({ADMIN_API, ONBOARDING_API, GAME_API})
        ApiResponse<Void> probe() {
            return ApiResponse.ok();
        }
    }

    record Member(Long id, String accessToken) {}

    /** 가입·로그인해 토큰을 받은 뒤, DB에서 역할과 상태를 바꾼다 (정지 계정은 로그인할 수 없어서 로그인 후에 바꾼다). */
    private Member member(Role role, AccountStatus status) throws Exception {
        int n = SEQUENCE.incrementAndGet();
        String email = "acl" + n + "@example.com";
        mvc.perform(
                        post("/api/auth/signup")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"%s\",\"password\":\"password1\",\"nickname\":\"권한%d\"}"
                                                .formatted(email, n)))
                .andExpect(status().isCreated());
        String body =
                mvc.perform(
                                post("/api/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                        .formatted(email)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        Long id = ((Number) JsonPath.read(body, "$.data.userId")).longValue();
        String token = JsonPath.read(body, "$.data.accessToken");
        change(id, role, status);
        return new Member(id, token);
    }

    private void change(Long userId, Role role, AccountStatus status) {
        jdbc.update(
                "UPDATE users SET role = ?, account_status = ? WHERE id = ?",
                role.name(),
                status.name(),
                userId);
        // 테스트 전체가 한 트랜잭션이라 JPA가 읽어 둔 값을 재사용한다. 바뀐 값이 읽히게 캐시를 비운다.
        entityManager.clear();
    }

    private ResultActions call(String path, String accessToken) throws Exception {
        var request = get(path);
        if (accessToken != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        }
        return mvc.perform(request);
    }

    /** 기대값: "OK" 이거나 거부 에러 코드. */
    private void expect(ResultActions result, String expected) throws Exception {
        switch (expected) {
            case "OK" -> result.andExpect(status().isOk());
            case "UNAUTHORIZED" ->
                    result.andExpect(status().isUnauthorized())
                            .andExpect(jsonPath("$.error.code").value(expected));
            default ->
                    result.andExpect(status().isForbidden())
                            .andExpect(jsonPath("$.success").value(false))
                            .andExpect(jsonPath("$.error.code").value(expected));
        }
    }

    static Stream<Arguments> accessMatrix() {
        String need = "VERIFICATION_REQUIRED";
        String no = "FORBIDDEN";
        String suspended = "ACCOUNT_SUSPENDED";
        //                  역할         상태                                   관리자  온보딩 게임
        return Stream.of(
                Arguments.of(Role.USER, AccountStatus.PENDING_VERIFICATION, no, "OK", need),
                Arguments.of(Role.USER, AccountStatus.UNDER_REVIEW, no, "OK", need),
                Arguments.of(Role.USER, AccountStatus.REJECTED, no, "OK", need),
                Arguments.of(Role.USER, AccountStatus.ACTIVE, no, "OK", "OK"),
                Arguments.of(Role.USER, AccountStatus.SUSPENDED, suspended, suspended, suspended),
                // 관리자라도 2단계 인증을 등록하지 않았으면 관리자 API는 닫혀 있다(등록한 경우는 아래 별도 테스트).
                Arguments.of(Role.ADMIN, AccountStatus.ACTIVE, "MFA_SETUP_REQUIRED", "OK", "OK"),
                Arguments.of(Role.ADMIN, AccountStatus.PENDING_VERIFICATION, no, "OK", need),
                Arguments.of(Role.ADMIN, AccountStatus.SUSPENDED, suspended, suspended, suspended));
    }

    @ParameterizedTest(name = "{0} / {1}")
    @MethodSource("accessMatrix")
    void 역할과_상태에_따라_API_종류별로_허용하거나_이유와_함께_거부한다(
            Role role, AccountStatus status, String admin, String onboarding, String game)
            throws Exception {
        Member m = member(role, status);

        expect(call(ADMIN_API, m.accessToken()), admin);
        expect(call(ONBOARDING_API, m.accessToken()), onboarding);
        expect(call(GAME_API, m.accessToken()), game);
    }

    @Test
    void 로그인하지_않으면_모든_보호된_API가_401이다() throws Exception {
        for (String path : new String[] {ADMIN_API, ONBOARDING_API, GAME_API}) {
            expect(call(path, null), "UNAUTHORIZED");
        }
    }

    @Test
    void 승인되면_이미_받은_토큰으로_바로_게임_API를_쓸_수_있다() throws Exception {
        Member m = member(Role.USER, AccountStatus.UNDER_REVIEW);
        expect(call(GAME_API, m.accessToken()), "VERIFICATION_REQUIRED");

        change(m.id(), Role.USER, AccountStatus.ACTIVE);

        expect(call(GAME_API, m.accessToken()), "OK");
    }

    @Test
    void 정지되면_이미_받은_토큰이_바로_막힌다() throws Exception {
        Member m = member(Role.USER, AccountStatus.ACTIVE);
        expect(call(GAME_API, m.accessToken()), "OK");

        change(m.id(), Role.USER, AccountStatus.SUSPENDED);

        expect(call(GAME_API, m.accessToken()), "ACCOUNT_SUSPENDED");
        expect(call(ONBOARDING_API, m.accessToken()), "ACCOUNT_SUSPENDED");
    }

    @Test
    void 관리자_권한을_회수하면_이미_받은_토큰도_관리자_API가_막힌다() throws Exception {
        Member m = member(Role.ADMIN, AccountStatus.ACTIVE);
        String mfaToken = VerificationTestSupport.enrollMfa(mvc, m.accessToken()).accessToken();
        expect(call(ADMIN_API, mfaToken), "OK");

        change(m.id(), Role.USER, AccountStatus.ACTIVE);

        expect(call(ADMIN_API, mfaToken), "FORBIDDEN");
    }

    @Test
    void 관리자는_2단계_인증을_마친_토큰으로만_관리자_API를_쓴다() throws Exception {
        Member m = member(Role.ADMIN, AccountStatus.ACTIVE);

        // 로그인만 한 토큰: 등록 전이라 등록이 필요하다고 알린다.
        expect(call(ADMIN_API, m.accessToken()), "MFA_SETUP_REQUIRED");

        // 등록을 마치면 새로 받은 토큰(2단계 인증 표시)으로 열린다. 처음 받은 토큰은 코드를 입력하지 않았으므로 여전히 코드 입력이 필요하다.
        String mfaToken = VerificationTestSupport.enrollMfa(mvc, m.accessToken()).accessToken();
        expect(call(ADMIN_API, mfaToken), "OK");
        expect(call(ADMIN_API, m.accessToken()), "MFA_REQUIRED");
    }

    @Test
    void 운영자가_2단계_인증_등록을_초기화하면_이미_받은_인증_토큰도_바로_막힌다() throws Exception {
        Member m = member(Role.ADMIN, AccountStatus.ACTIVE);
        String mfaToken = VerificationTestSupport.enrollMfa(mvc, m.accessToken()).accessToken();
        expect(call(ADMIN_API, mfaToken), "OK");

        // 앱을 잃어버린 관리자를 위해 운영자가 DB에서 등록을 지운 상황
        entityManager.flush();
        jdbc.update("DELETE FROM admin_totp WHERE user_id = ?", m.id());
        entityManager.clear();

        expect(call(ADMIN_API, mfaToken), "MFA_SETUP_REQUIRED");
    }

    @Test
    void 일반_회원은_2단계_인증_API를_쓸_수_없다() throws Exception {
        Member m = member(Role.USER, AccountStatus.ACTIVE);

        mvc.perform(
                        post("/api/auth/mfa/setup")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + m.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    void 토큰의_role이_ADMIN이어도_DB의_역할이_USER면_관리자_API는_거부한다() throws Exception {
        Member m = member(Role.USER, AccountStatus.ACTIVE);
        // 올바른 서명 키로 만들었지만 role만 ADMIN으로 적은 토큰. 토큰의 값은 믿지 않는다.
        Instant now = Instant.now();
        JwtClaimsSet claims =
                JwtClaimsSet.builder()
                        .issuer("ubnori")
                        .subject(String.valueOf(m.id()))
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(600))
                        .claim("role", "ADMIN")
                        .build();
        String forged =
                jwtEncoder
                        .encode(
                                JwtEncoderParameters.from(
                                        JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                        .getTokenValue();

        expect(call(ADMIN_API, forged), "FORBIDDEN");
        expect(call(GAME_API, forged), "OK");
    }

    @Test
    void 삭제된_회원의_토큰은_401이다() throws Exception {
        Member m = member(Role.USER, AccountStatus.ACTIVE);
        jdbc.update("DELETE FROM users WHERE id = ?", m.id());
        entityManager.clear();

        expect(call(GAME_API, m.accessToken()), "UNAUTHORIZED");
    }

    @Test
    void 목록에_없는_경로도_기본적으로_인증을_마친_회원만_접근할_수_있다() throws Exception {
        Member pending = member(Role.USER, AccountStatus.PENDING_VERIFICATION);
        Member active = member(Role.USER, AccountStatus.ACTIVE);

        // 인증 전 회원에게는 경로가 있는지 없는지도 알려주지 않고 먼저 막는다.
        expect(call("/api/something-new", pending.accessToken()), "VERIFICATION_REQUIRED");
        call("/api/something-new", active.accessToken())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void 문서와_헬스체크는_로그인_없이_볼_수_있다() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
