package com.ubnori.verification;

import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.nio.charset.StandardCharsets;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 같은 회원이 신청 버튼을 두 번 눌러 요청이 동시에 들어오는 경우. 트랜잭션 없이 실제로 커밋되는 상황이어야 의미가 있어서 {@code @Transactional}을 쓰지
 * 않고, 끝나면 만든 데이터를 직접 지운다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class VerificationConcurrencyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UniversityRepository universityRepository;

    private Long universityId;
    private Long userId;

    @AfterEach
    void cleanUp() {
        if (userId != null) {
            jdbc.update(
                    "DELETE d FROM verification_document d JOIN verification_request r ON"
                            + " r.id = d.verification_request_id WHERE r.user_id = ?",
                    userId);
            jdbc.update("DELETE FROM verification_request WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM user_consent WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
        if (universityId != null) {
            jdbc.update("DELETE FROM university WHERE id = ?", universityId);
        }
    }

    @Test
    void 동시에_두_번_신청해도_한_건만_저장되고_나머지는_심사_중으로_거절된다() throws Exception {
        University university =
                universityRepository.save(
                        University.builder()
                                .name("동시성테스트대학교")
                                .shortName("동시성")
                                .primaryColor("#14213D")
                                .active(true)
                                .build());
        universityId = university.getId();
        Member member = signupAndLogin(mvc, "동시");
        userId = member.id();
        String body =
                "{\"universityId\":%d,\"academicStatus\":\"ENROLLED\",\"documentKeys\":[\"%s\"]}"
                        .formatted(
                                universityId,
                                upload(
                                        mvc,
                                        member,
                                        "application/pdf",
                                        "한 번만".getBytes(StandardCharsets.UTF_8)));
        // 서로 다른 파일을 붙인 두 요청이 동시에 들어오는 경우도 같아야 하므로, 두 번째는 파일을 따로 올린다.
        String body2 =
                "{\"universityId\":%d,\"academicStatus\":\"ENROLLED\",\"documentKeys\":[\"%s\"]}"
                        .formatted(
                                universityId,
                                upload(
                                        mvc,
                                        member,
                                        "application/pdf",
                                        "두 번째".getBytes(StandardCharsets.UTF_8)));

        int attempts = 6;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            String requestBody = i % 2 == 0 ? body : body2;
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return mvc.perform(
                                                post("/api/verifications")
                                                        .header(
                                                                HttpHeaders.AUTHORIZATION,
                                                                "Bearer " + member.accessToken())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(requestBody))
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

        assertThat(statuses.stream().filter(s -> s == 201)).hasSize(1);
        assertThat(statuses.stream().filter(s -> s == 409)).hasSize(attempts - 1);
        Integer requests =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM verification_request WHERE user_id = ?",
                        Integer.class,
                        userId);
        assertThat(requests).isEqualTo(1);
        String account =
                jdbc.queryForObject(
                        "SELECT account_status FROM users WHERE id = ?", String.class, userId);
        assertThat(account).isEqualTo("UNDER_REVIEW");
    }

    @Test
    void 동시에_두_번_변경을_신청해도_한_건만_저장된다() throws Exception {
        University university =
                universityRepository.save(
                        University.builder()
                                .name("변경동시성대학교")
                                .shortName("변동시")
                                .primaryColor("#14213D")
                                .active(true)
                                .build());
        universityId = university.getId();
        Member member = signupAndLogin(mvc, "변동");
        userId = member.id();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?,"
                        + " academic_status = 'ENROLLED' WHERE id = ?",
                universityId,
                userId);
        String body =
                "{\"universityId\":%d,\"academicStatus\":\"ON_LEAVE\",\"documentKeys\":[\"%s\"]}"
                        .formatted(
                                universityId,
                                upload(
                                        mvc,
                                        member,
                                        "application/pdf",
                                        "휴학".getBytes(StandardCharsets.UTF_8)));

        int attempts = 6;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                var response =
                                        mvc.perform(
                                                        post("/api/verifications")
                                                                .header(
                                                                        HttpHeaders.AUTHORIZATION,
                                                                        "Bearer "
                                                                                + member
                                                                                        .accessToken())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(body))
                                                .andReturn()
                                                .getResponse();
                                return response.getStatus() == 201
                                        ? "201"
                                        : JsonPath.read(
                                                response.getContentAsString(), "$.error.code");
                            }));
        }
        start.countDown();
        List<String> outcomes = new ArrayList<>();
        for (Future<String> result : results) {
            outcomes.add(result.get());
        }
        pool.shutdown();

        assertThat(outcomes.stream().filter("201"::equals)).hasSize(1);
        assertThat(outcomes.stream().filter("VERIFICATION_IN_REVIEW"::equals))
                .hasSize(attempts - 1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM verification_request WHERE user_id = ?",
                                Integer.class,
                                userId))
                .isEqualTo(1);
    }
}
