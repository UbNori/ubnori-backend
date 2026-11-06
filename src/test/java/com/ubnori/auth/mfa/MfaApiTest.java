package com.ubnori.auth.mfa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.auth.token.RefreshTokenCookies;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 관리자 2단계 인증의 등록·코드 확인을 실제 보안 설정, MySQL, Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MfaApiTest {

    private static final String ADMIN_API = "/api/admin/verifications";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired TotpSecretCipher cipher;
    @MockitoSpyBean MfaSessions mfaSessions;

    /** 가입·로그인한 사람. 로그인 응답의 Refresh 쿠키도 들고 있다. */
    record Login(long id, String accessToken, Cookie refreshCookie) {}

    private Login login(String role, String status) throws Exception {
        int n = SEQUENCE.incrementAndGet();
        String email = "mfa" + n + "@example.com";
        mvc.perform(
                        post("/api/auth/signup")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"%s\",\"password\":\"password1\",\"nickname\":\"인증%d\"}"
                                                .formatted(email, n)))
                .andExpect(status().isCreated());
        MvcResult result =
                mvc.perform(
                                post("/api/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                        .formatted(email)))
                        .andExpect(status().isOk())
                        .andReturn();
        String body = result.getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(body, "$.data.userId")).longValue();
        em.flush();
        jdbc.update("UPDATE users SET role = ?, account_status = ? WHERE id = ?", role, status, id);
        em.clear();
        return new Login(
                id,
                JsonPath.read(body, "$.data.accessToken"),
                result.getResponse().getCookie(RefreshTokenCookies.NAME));
    }

    private Login admin() throws Exception {
        return login("ADMIN", "ACTIVE");
    }

    private ResultActions send(String url, String accessToken, Cookie cookie, String body)
            throws Exception {
        var request = post(url).contentType(MediaType.APPLICATION_JSON);
        if (accessToken != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        }
        if (cookie != null) {
            request.cookie(cookie);
        }
        if (body != null) {
            request.content(body);
        }
        return mvc.perform(request);
    }

    private ResultActions setup(Login who) throws Exception {
        return send("/api/auth/mfa/setup", who.accessToken(), who.refreshCookie(), null);
    }

    private ResultActions enable(Login who, String code) throws Exception {
        return send(
                "/api/auth/mfa/enable",
                who.accessToken(),
                who.refreshCookie(),
                "{\"code\":\"%s\"}".formatted(code));
    }

    private ResultActions verify(Login who, String code) throws Exception {
        return send(
                "/api/auth/mfa/verify",
                who.accessToken(),
                who.refreshCookie(),
                "{\"code\":\"%s\"}".formatted(code));
    }

    private ResultActions adminApi(String accessToken) throws Exception {
        return mvc.perform(
                get(ADMIN_API).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    private static String codeFor(byte[] secret, long stepOffset) {
        return Totp.codeAt(secret, Totp.stepAt(Instant.now()) + stepOffset);
    }

    /** 등록을 시작하고 비밀키를 받는다. */
    private byte[] startSetup(Login who) throws Exception {
        String body =
                setup(who)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return Totp.fromBase32(JsonPath.read(body, "$.data.secret"));
    }

    /** 등록을 끝낸다. 돌려주는 값은 등록하면서 받은 토큰과 쿠키다. */
    private Login enroll(Login who, byte[] secret) throws Exception {
        MvcResult result = enable(who, codeFor(secret, 0)).andExpect(status().isOk()).andReturn();
        String body = result.getResponse().getContentAsString();
        return new Login(
                who.id(),
                JsonPath.read(body, "$.data.accessToken"),
                result.getResponse().getCookie(RefreshTokenCookies.NAME));
    }

    private static boolean hasMfaClaim(String accessToken) {
        String payload = new String(Base64.getUrlDecoder().decode(accessToken.split("\\.")[1]));
        return payload.contains("\"mfa\":true");
    }

    // ---- 등록 시작 ----

    @Test
    void 등록을_시작하면_앱에_넣을_비밀키와_등록_주소를_받고_DB에는_암호화해_저장된다() throws Exception {
        Login admin = admin();

        String body =
                setup(admin)
                        .andExpect(status().isOk())
                        .andExpect(
                                jsonPath("$.data.otpauthUri")
                                        .value(org.hamcrest.Matchers.startsWith("otpauth://totp/")))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        String secret = JsonPath.read(body, "$.data.secret");
        assertThat(secret).matches("[A-Z2-7]{32}");
        assertThat((String) JsonPath.read(body, "$.data.otpauthUri")).contains("secret=" + secret);
        em.flush();
        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT secret_encrypted, enabled_at, last_used_step FROM admin_totp WHERE user_id = ?",
                        admin.id());
        assertThat((String) row.get("secret_encrypted")).doesNotContain(secret);
        assertThat(cipher.decrypt((String) row.get("secret_encrypted"), admin.id()))
                .isEqualTo(Totp.fromBase32(secret));
        // 코드를 확인하기 전까지는 켜지지 않는다.
        assertThat(row.get("enabled_at")).isNull();
    }

    @Test
    void 등록을_끝내기_전에_다시_시작하면_비밀키를_새로_받고_앞의_것은_쓸_수_없다() throws Exception {
        Login admin = admin();
        byte[] first = startSetup(admin);
        byte[] second = startSetup(admin);

        assertThat(second).isNotEqualTo(first);
        enable(admin, codeFor(first, 0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_MFA_CODE"));
        enable(admin, codeFor(second, 0)).andExpect(status().isOk());
    }

    @Test
    void 등록을_하지_않고_코드_확인을_시도하면_먼저_등록하라고_한다() throws Exception {
        Login admin = admin();

        verify(admin, "123456")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("MFA_SETUP_REQUIRED"));
        // 등록을 시작만 하고 확인하지 않은 상태도 마찬가지다.
        startSetup(admin);
        verify(admin, "123456")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("MFA_SETUP_REQUIRED"));
    }

    @Test
    void 등록을_시작하지_않고_등록을_끝내려_하면_409다() throws Exception {
        enable(admin(), "123456")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MFA_NOT_SET_UP"));
    }

    // ---- 등록 완료 ----

    @Test
    void 틀린_코드로는_등록이_끝나지_않고_관리자_API도_열리지_않는다() throws Exception {
        Login admin = admin();
        byte[] secret = startSetup(admin);
        String wrong = codeFor(secret, 0).equals("000000") ? "000001" : "000000";

        enable(admin, wrong)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_MFA_CODE"));

        adminApi(admin.accessToken())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("MFA_SETUP_REQUIRED"));
    }

    @Test
    void 맞는_코드로_등록하면_인증_표시가_담긴_새_토큰과_쿠키를_받고_관리자_API가_열린다() throws Exception {
        Login admin = admin();
        byte[] secret = startSetup(admin);

        MvcResult result =
                enable(admin, codeFor(secret, 0))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                        .andReturn();

        String newToken =
                JsonPath.read(result.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(hasMfaClaim(newToken)).isTrue();
        Cookie newCookie = result.getResponse().getCookie(RefreshTokenCookies.NAME);
        assertThat(newCookie).isNotNull();
        assertThat(newCookie.isHttpOnly()).isTrue();
        assertThat(newCookie.getValue()).isNotEqualTo(admin.refreshCookie().getValue());
        adminApi(newToken).andExpect(status().isOk());
        // 등록 전에 받은 토큰은 코드를 입력하지 않았으므로 이제 등록은 했지만 코드 입력이 필요하다고 나온다.
        adminApi(admin.accessToken())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("MFA_REQUIRED"));
        em.flush();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT enabled_at IS NOT NULL FROM admin_totp WHERE user_id = ?",
                                Boolean.class,
                                admin.id()))
                .isTrue();
    }

    @Test
    void 등록을_마친_뒤에는_등록을_다시_시작하거나_끝낼_수_없다() throws Exception {
        Login admin = admin();
        byte[] secret = startSetup(admin);
        enroll(admin, secret);

        setup(admin)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MFA_ALREADY_ENABLED"));
        enable(admin, codeFor(secret, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MFA_ALREADY_ENABLED"));
    }

    // ---- 로그인 뒤 코드 확인 ----

    @Test
    void 등록한_관리자는_새로_로그인하면_코드를_입력해야_관리자_API가_열린다() throws Exception {
        Login first = admin();
        byte[] secret = startSetup(first);
        enroll(first, secret);
        // 같은 계정으로 다시 로그인한 상황(새 기기). 비밀번호만으로는 관리자 API가 열리지 않는다.
        Login again = loginAgain(first);
        adminApi(again.accessToken())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("MFA_REQUIRED"));

        // 등록 때 쓴 시간 단위의 코드는 다시 쓸 수 없어서, 다음 단위의 코드(허용 범위 안)를 쓴다.
        MvcResult result = verify(again, codeFor(secret, 1)).andExpect(status().isOk()).andReturn();

        String token =
                JsonPath.read(result.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(hasMfaClaim(token)).isTrue();
        adminApi(token).andExpect(status().isOk());
    }

    @Test
    void 같은_코드를_다시_쓸_수_없다_가로채서_다시_보내는_공격() throws Exception {
        Login first = admin();
        byte[] secret = startSetup(first);
        enroll(first, secret);
        Login second = loginAgain(first);
        String code = codeFor(secret, 1);
        verify(second, code).andExpect(status().isOk());

        Login third = loginAgain(first);
        verify(third, code)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_MFA_CODE"));
        // 등록할 때 쓴 코드도 마찬가지다.
        verify(third, codeFor(secret, 0)).andExpect(status().isBadRequest());
    }

    @Test
    void 코드를_여러_번_틀리면_잠기고_그동안은_맞는_코드도_거절한다() throws Exception {
        Login first = admin();
        byte[] secret = startSetup(first);
        enroll(first, secret);
        Login again = loginAgain(first);
        String wrong = codeFor(secret, 1).equals("000000") ? "000001" : "000000";

        for (int i = 0; i < 5; i++) {
            verify(again, wrong)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_MFA_CODE"));
        }

        verify(again, codeFor(secret, 1))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("MFA_LOCKED"));
    }

    @Test
    void 코드가_맞으면_틀린_횟수가_지워진다() throws Exception {
        Login first = admin();
        byte[] secret = startSetup(first);
        enroll(first, secret);
        Login again = loginAgain(first);
        String wrong = codeFor(secret, 1).equals("000000") ? "000001" : "000000";
        for (int i = 0; i < 4; i++) {
            verify(again, wrong).andExpect(status().isBadRequest());
        }

        verify(again, codeFor(secret, 1)).andExpect(status().isOk());

        // 다시 4번 틀려도 잠기지 않는다(횟수가 처음부터 다시 세어진다).
        Login third = loginAgain(first);
        for (int i = 0; i < 4; i++) {
            verify(third, wrong).andExpect(status().isBadRequest());
        }
    }

    // ---- 입력·권한 ----

    @Test
    void 코드가_여섯_자리_숫자가_아니면_코드_칸_오류로_거절한다() throws Exception {
        Login admin = admin();
        startSetup(admin);

        for (String bad : new String[] {"", "12345", "1234567", "12a456", " 12345"}) {
            enable(admin, bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.details[0].field").value("code"));
        }
        send("/api/auth/mfa/enable", admin.accessToken(), null, "{}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void 일반_회원과_비로그인과_정지된_관리자는_쓸_수_없다() throws Exception {
        Login user = login("USER", "ACTIVE");
        Login suspendedAdmin = login("ADMIN", "SUSPENDED");
        Login pendingAdmin = login("ADMIN", "PENDING_VERIFICATION");

        for (String url :
                List.of("/api/auth/mfa/setup", "/api/auth/mfa/enable", "/api/auth/mfa/verify")) {
            String body = url.endsWith("setup") ? null : "{\"code\":\"123456\"}";
            send(url, user.accessToken(), null, body)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
            send(url, null, null, body).andExpect(status().isUnauthorized());
            send(url, suspendedAdmin.accessToken(), null, body)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));
            send(url, pendingAdmin.accessToken(), null, body).andExpect(status().isForbidden());
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM admin_totp WHERE user_id IN (?, ?, ?)",
                                Integer.class,
                                user.id(),
                                suspendedAdmin.id(),
                                pendingAdmin.id()))
                .isZero();
    }

    // ---- 감사 기록 ----

    @Test
    void 등록과_코드_확인은_감사_기록에_남는다() throws Exception {
        Login first = admin();
        byte[] secret = startSetup(first);
        enroll(first, secret);
        verify(loginAgain(first), codeFor(secret, 1)).andExpect(status().isOk());

        em.flush();
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        "SELECT action, target_type, target_id, ip_address FROM admin_audit_log WHERE admin_id = ? ORDER BY id",
                        first.id());
        assertThat(rows)
                .extracting(r -> r.get("action"))
                .containsExactly("ENABLE_MFA", "VERIFY_MFA");
        assertThat(rows)
                .allSatisfy(
                        r -> {
                            assertThat(r.get("target_type")).isEqualTo("ADMIN_TOTP");
                            assertThat(((Number) r.get("target_id")).longValue())
                                    .isEqualTo(first.id());
                            assertThat(r.get("ip_address")).isEqualTo("127.0.0.1");
                        });
    }

    @Test
    void 틀린_코드는_감사_기록에_남기지_않는다() throws Exception {
        Login admin = admin();
        startSetup(admin);

        enable(admin, "000000").andExpect(status().isBadRequest());

        em.flush();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM admin_audit_log WHERE admin_id = ?",
                                Integer.class,
                                admin.id()))
                .isZero();
    }

    // ---- 재발급이 인증 표시를 이어받는다 ----

    private MvcResult refresh(Cookie cookie) throws Exception {
        return mvc.perform(post("/api/auth/refresh").cookie(cookie)).andReturn();
    }

    @Test
    void 로그인이_유지되는_동안_재발급해도_인증_표시가_이어진다() throws Exception {
        Login admin = admin();
        byte[] secret = startSetup(admin);
        Login enrolled = enroll(admin, secret);

        MvcResult refreshed = refresh(enrolled.refreshCookie());

        assertThat(refreshed.getResponse().getStatus()).isEqualTo(200);
        String token =
                JsonPath.read(refreshed.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(hasMfaClaim(token)).isTrue();
        adminApi(token).andExpect(status().isOk());
        // 한 번 쓴 Refresh 토큰은 다시 쓸 수 없다(기존 규칙 그대로).
        assertThat(refresh(enrolled.refreshCookie()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void 인증을_마치면_그_전의_Refresh_토큰은_폐기된다() throws Exception {
        Login admin = admin();
        byte[] secret = startSetup(admin);
        enroll(admin, secret);

        // 등록하기 전 로그인의 쿠키: 같은 로그인을 새 토큰으로 이어 가면서 폐기되었다.
        assertThat(refresh(admin.refreshCookie()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void 인증_유효_시간이_지난_뒤의_재발급은_표시를_빼고_다시_코드를_입력하게_한다() throws Exception {
        Login admin = admin();
        byte[] secret = startSetup(admin);
        Login enrolled = enroll(admin, secret);
        // 코드를 입력한 지 유효 시간이 지난 상황
        doReturn(false).when(mfaSessions).isActive(any(Instant.class));

        MvcResult refreshed = refresh(enrolled.refreshCookie());

        String token =
                JsonPath.read(refreshed.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(hasMfaClaim(token)).isFalse();
        adminApi(token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("MFA_REQUIRED"));
    }

    @Test
    void 일반_로그인은_관리자여도_인증_표시가_없고_재발급해도_생기지_않는다() throws Exception {
        Login first = admin();
        byte[] secret = startSetup(first);
        enroll(first, secret);
        Login again = loginAgain(first);

        assertThat(hasMfaClaim(again.accessToken())).isFalse();
        MvcResult refreshed = refresh(again.refreshCookie());
        String token =
                JsonPath.read(refreshed.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(hasMfaClaim(token)).isFalse();
    }

    /** 같은 계정으로 다시 로그인한다(새 기기에서 로그인한 것). */
    private Login loginAgain(Login who) throws Exception {
        String email =
                jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, who.id());
        MvcResult result =
                mvc.perform(
                                post("/api/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                        .formatted(email)))
                        .andExpect(status().isOk())
                        .andReturn();
        String body = result.getResponse().getContentAsString();
        return new Login(
                who.id(),
                JsonPath.read(body, "$.data.accessToken"),
                result.getResponse().getCookie(RefreshTokenCookies.NAME));
    }
}
