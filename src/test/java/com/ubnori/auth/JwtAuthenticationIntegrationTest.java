package com.ubnori.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.auth.token.JwtProperties;
import com.ubnori.auth.token.JwtService;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.user.Role;
import com.ubnori.user.User;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 가입 → 로그인 → 토큰으로 보호된 API 호출 → 재발급 → 로그아웃까지, 실제 MySQL·Redis로 확인한다. */
@Import({TestcontainersConfiguration.class, JwtAuthenticationIntegrationTest.ProbeController.class})
@SpringBootTest(properties = "ubnori.jwt.cookie-secure=true")
@AutoConfigureMockMvc
@Transactional
class JwtAuthenticationIntegrationTest {

    private static final Pattern REFRESH_COOKIE = Pattern.compile("refresh_token=([^;]*)");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired JwtEncoder jwtEncoder;
    @Autowired JwtProperties jwtProperties;

    /** 로그인한 사용자만 부를 수 있는, 테스트 전용 보호된 API. */
    @RestController
    static class ProbeController {
        @GetMapping("/probe/me")
        ApiResponse<Map<String, Object>> me(Authentication authentication) {
            List<String> authorities =
                    authentication.getAuthorities().stream()
                            .map(GrantedAuthority::getAuthority)
                            .toList();
            return ApiResponse.ok(
                    Map.of("name", authentication.getName(), "authorities", authorities));
        }
    }

    record Session(
            String accessToken, String refreshToken, String setCookie, String body, Long userId) {}

    private ResultActions json(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Session signupAndLogin(String email, String nickname) throws Exception {
        json(
                        "/api/auth/signup",
                        "{\"email\":\"%s\",\"password\":\"password1\",\"nickname\":\"%s\"}"
                                .formatted(email, nickname))
                .andExpect(status().isCreated());
        MvcResult login =
                json(
                                "/api/auth/login",
                                "{\"email\":\"%s\",\"password\":\"password1\"}".formatted(email))
                        .andExpect(status().isOk())
                        .andReturn();
        return session(login);
    }

    private static Session session(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        Matcher m = REFRESH_COOKIE.matcher(setCookie == null ? "" : setCookie);
        String refresh = m.find() ? m.group(1) : null;
        Object access = JsonPath.read(body, "$.data.accessToken");
        Object userId = JsonPath.read(body, "$.data.userId");
        return new Session(
                String.valueOf(access), refresh, setCookie, body, ((Number) userId).longValue());
    }

    /** 학적 인증을 마친 회원으로 바꾼다. 테스트가 한 트랜잭션이라 JPA 캐시를 비워 바뀐 값이 읽히게 한다. */
    private void activate(Long userId) {
        jdbc.update("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", userId);
        entityManager.clear();
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return refreshToken == null
                ? mvc.perform(post("/api/auth/refresh"))
                : mvc.perform(
                        post("/api/auth/refresh")
                                .cookie(new Cookie("refresh_token", refreshToken)));
    }

    @Test
    void 로그인하면_Access_토큰은_본문으로_Refresh_토큰은_보안_쿠키로_내려간다() throws Exception {
        Session s = signupAndLogin("flow1@example.com", "흐름하나");

        assertThat(s.accessToken()).isNotBlank();
        assertThat(JsonPath.<String>read(s.body(), "$.data.tokenType")).isEqualTo("Bearer");
        assertThat(JsonPath.<Integer>read(s.body(), "$.data.expiresIn")).isEqualTo(1800);
        assertThat(s.body()).doesNotContain(s.refreshToken());
        assertThat(s.setCookie())
                .contains(
                        "HttpOnly",
                        "Secure",
                        "SameSite=Strict",
                        "Path=/api/auth",
                        "Max-Age=1209600");
        assertThat(s.refreshToken()).hasSizeGreaterThanOrEqualTo(43);
    }

    @Test
    void 프런트_출처에서_로그인하면_쿠키와_함께_CORS_헤더가_내려간다() throws Exception {
        json(
                        "/api/auth/signup",
                        "{\"email\":\"cors1@example.com\",\"password\":\"password1\",\"nickname\":\"교차출처\"}")
                .andExpect(status().isCreated());

        // local 프로파일의 기본 허용 출처(Vite 개발 서버)에서 보낸 로그인 요청
        mvc.perform(
                        post("/api/auth/login")
                                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"cors1@example.com\",\"password\":\"password1\"}"))
                .andExpect(status().isOk())
                .andExpect(
                        header().string(
                                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                                        "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(
                        header().string(HttpHeaders.SET_COOKIE, containsString("refresh_token=")));

        // 사전 요청도 로그인 없이 통과한다.
        mvc.perform(
                        options("/api/auth/refresh")
                                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(
                        header().string(
                                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                                        "http://localhost:5173"));
    }

    @Test
    void Access_토큰으로_보호된_API를_호출할_수_있고_역할과_상태가_권한으로_바뀐다() throws Exception {
        Session s = signupAndLogin("flow2@example.com", "흐름둘");
        activate(s.userId());

        mvc.perform(get("/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value(String.valueOf(s.userId())))
                .andExpect(jsonPath("$.data.authorities", hasItem("ROLE_USER")))
                .andExpect(jsonPath("$.data.authorities", hasItem("STATUS_ACTIVE")));
    }

    @Test
    void 토큰이_없거나_잘못됐으면_공통_형식의_401이다() throws Exception {
        Session s = signupAndLogin("flow3@example.com", "흐름셋");
        String tampered = s.accessToken().substring(0, s.accessToken().length() - 3) + "abc";

        for (String authorization :
                new String[] {null, "Bearer garbage", "Bearer " + tampered, "Basic abc"}) {
            var request = get("/probe/me");
            if (authorization != null) {
                request.header(HttpHeaders.AUTHORIZATION, authorization);
            }
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        }
    }

    @Test
    void 만료된_Access_토큰은_거부한다() throws Exception {
        User user = User.builder().email("x@example.com").nickname("만료").role(Role.USER).build();
        ReflectionTestUtils.setField(user, "id", 1L);
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String expired =
                new JwtService(jwtEncoder, jwtProperties, twoHoursAgo)
                        .issueAccessToken(user)
                        .value();

        mvc.perform(get("/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void 로그인_전_API는_낡은_Authorization_헤더가_있어도_동작한다() throws Exception {
        mvc.perform(
                        post("/api/auth/signup")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer expired-or-garbage")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"stale@example.com\",\"password\":\"password1\",\"nickname\":\"낡은헤더\"}"))
                .andExpect(status().isCreated());
        mvc.perform(
                        post("/api/auth/login")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer expired-or-garbage")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"stale@example.com\",\"password\":\"password1\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void 재발급하면_새_토큰_한_쌍이_나오고_쓴_Refresh_토큰은_다시_쓸_수_없다() throws Exception {
        Session first = signupAndLogin("flow4@example.com", "흐름넷");
        activate(first.userId());

        Session second =
                session(refresh(first.refreshToken()).andExpect(status().isOk()).andReturn());

        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(second.userId()).isEqualTo(first.userId());
        // 새 Access 토큰으로 보호된 API를 호출할 수 있다.
        mvc.perform(
                        get("/probe/me")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + second.accessToken()))
                .andExpect(status().isOk());
        // 처음 받은 Refresh 토큰은 이미 썼으므로 거부되고 쿠키가 지워진다.
        refresh(first.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
        // 새로 받은 Refresh 토큰은 계속 쓸 수 있다.
        refresh(second.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void Refresh_쿠키가_없거나_엉뚱한_값이면_401이다() throws Exception {
        refresh(null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
        refresh("not-a-real-token")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void 로그아웃하면_Refresh_토큰이_폐기되고_쿠키가_지워진다() throws Exception {
        Session s = signupAndLogin("flow5@example.com", "흐름다섯");

        // 로그아웃은 Access 토큰이 만료된 상태에서도 부를 수 있도록 Authorization 없이 호출한다.
        mvc.perform(post("/api/auth/logout").cookie(new Cookie("refresh_token", s.refreshToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        refresh(s.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void 쿠키가_없어도_로그아웃은_성공한다() throws Exception {
        mvc.perform(post("/api/auth/logout"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("error"))));
    }

    @Test
    void 로그인_후_정지된_계정은_재발급받을_수_없다() throws Exception {
        Session s = signupAndLogin("flow6@example.com", "흐름여섯");
        jdbc.update("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", s.userId());
        // 테스트 전체가 한 트랜잭션이라 JPA가 읽어 둔 회원 객체를 재사용한다. JDBC로 바꾼 값이 보이도록 캐시를 비운다.
        entityManager.clear();

        refresh(s.refreshToken())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));
        // 정지 확인 전에 이미 소진된 토큰이므로 다시 시도해도 쓸 수 없다.
        refresh(s.refreshToken()).andExpect(status().isUnauthorized());
    }
}
