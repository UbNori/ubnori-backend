package com.ubnori.auth;

import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.util.List;
import java.util.concurrent.Callable;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** 같은 탈퇴 요청이 겹쳐도 한 번만 처리되는지(행 잠금). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class WithdrawalConcurrencyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    private Long userId;

    @AfterEach
    void cleanUp() {
        if (userId != null) {
            jdbc.update("DELETE FROM user_consent WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
    }

    @Test
    void 비밀번호가_맞는_탈퇴_요청을_동시에_두_번_보내면_하나만_성공한다() throws Exception {
        Member member = signupAndLogin(mvc, "탈퇴동시");
        userId = member.id();
        CountDownLatch go = new CountDownLatch(1);
        Callable<Integer> call =
                () -> {
                    go.await();
                    return mvc.perform(
                                    post("/api/auth/withdraw")
                                            .header(
                                                    HttpHeaders.AUTHORIZATION,
                                                    "Bearer " + member.accessToken())
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content("{\"password\":\"password1\"}"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = List.of(pool.submit(call), pool.submit(call));
            go.countDown();
            List<Integer> statuses = List.of(results.get(0).get(), results.get(1).get());

            assertThat(statuses).containsExactlyInAnyOrder(200, 401);
        } finally {
            pool.shutdownNow();
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT account_status FROM users WHERE id = ?",
                                String.class,
                                userId))
                .isEqualTo("WITHDRAWN");
    }
}
