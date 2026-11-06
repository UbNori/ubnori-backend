package com.ubnori.auth.mfa;

import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 같은 코드를 동시에 여러 번 보내도 한 번만 통과해야 한다(가로챈 코드를 여러 곳에서 동시에 쓰는 공격). 실제로 커밋되는 상황이어야 의미가 있어서
 * {@code @Transactional}을 쓰지 않고, 끝나면 만든 데이터를 직접 지운다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class MfaReplayConcurrencyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private Long adminId;

    @AfterEach
    void cleanUp() {
        if (adminId != null) {
            jdbc.update("DELETE FROM admin_audit_log WHERE admin_id = ?", adminId);
            jdbc.update("DELETE FROM admin_totp WHERE user_id = ?", adminId);
            jdbc.update("DELETE FROM user_consent WHERE user_id = ?", adminId);
            jdbc.update("DELETE FROM users WHERE id = ?", adminId);
            redis.delete("mfa-fail:" + adminId);
        }
    }

    @Test
    void 같은_코드를_동시에_보내도_한_번만_통과한다() throws Exception {
        Member admin = signupAndLogin(mvc, "동시인증");
        adminId = admin.id();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?", adminId);
        VerificationTestSupport.Mfa mfa =
                VerificationTestSupport.enrollMfa(mvc, admin.accessToken());
        // 등록 때 쓴 단위(0)와 겹치지 않는 다음 단위(+1)의 코드를 여러 곳에서 동시에 보낸다.
        String code = Totp.codeAt(mfa.secret(), Totp.stepAt(Instant.now()) + 1);
        // 로그인 토큰은 인증 표시가 없는 새 로그인이어야 하므로 한 번 더 로그인한다. 같은 로그인으로 여러 번 보내도 결과는 같다.
        String freshToken = login(adminId);

        int attempts = 6;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return mvc.perform(
                                                post("/api/auth/mfa/verify")
                                                        .header(
                                                                HttpHeaders.AUTHORIZATION,
                                                                "Bearer " + freshToken)
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                "{\"code\":\"%s\"}"
                                                                        .formatted(code)))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get());
        }
        pool.shutdown();

        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(1);
        assertThat(statuses.stream().filter(s -> s == 400)).hasSize(attempts - 1);
    }

    private String login(long userId) throws Exception {
        String email =
                jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
        String body =
                mvc.perform(
                                post("/api/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                        .formatted(email)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return JsonPath.read(body, "$.data.accessToken");
    }
}
