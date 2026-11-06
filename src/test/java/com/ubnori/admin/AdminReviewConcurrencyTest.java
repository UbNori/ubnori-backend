package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * 관리자 여럿이 같은 신청을 동시에 승인·반려하는 경우. 트랜잭션 없이 실제로 커밋되는 상황이어야 의미가 있어서 {@code @Transactional}을 쓰지 않고, 끝나면
 * 만든 데이터를 직접 지운다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminReviewConcurrencyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UniversityRepository universityRepository;

    private Long universityId;
    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long id : userIds) {
            jdbc.update("DELETE FROM admin_audit_log WHERE admin_id = ?", id);
            jdbc.update(
                    "DELETE d FROM verification_document d JOIN verification_request r ON"
                            + " r.id = d.verification_request_id WHERE r.user_id = ?",
                    id);
            jdbc.update("DELETE FROM verification_request WHERE user_id = ?", id);
        }
        userIds.forEach(id -> jdbc.update("DELETE FROM admin_totp WHERE user_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM user_consent WHERE user_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM users WHERE id = ?", id));
        if (universityId != null) {
            jdbc.update("DELETE FROM university WHERE id = ?", universityId);
        }
    }

    private Member newAdmin(String prefix) throws Exception {
        Member admin = signupAndLogin(mvc, prefix);
        userIds.add(admin.id());
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        return enrollMfa(mvc, admin);
    }

    @Test
    void 여러_관리자가_동시에_승인과_반려를_눌러도_한_번만_처리되고_결과가_서로_맞는다() throws Exception {
        universityId =
                universityRepository
                        .save(
                                University.builder()
                                        .name("동시심사대학교")
                                        .shortName("동시심")
                                        .primaryColor("#14213D")
                                        .active(true)
                                        .build())
                        .getId();
        Member applicant = signupAndLogin(mvc, "동시신청");
        userIds.add(applicant.id());
        String key =
                upload(mvc, applicant, "application/pdf", "동시".getBytes(StandardCharsets.UTF_8));
        mvc.perform(
                        post("/api/verifications")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + applicant.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"universityId\":%d,\"academicStatus\":\"ENROLLED\",\"documentKeys\":[\"%s\"]}"
                                                .formatted(universityId, key)))
                .andExpect(status().isCreated());
        long requestId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_request WHERE user_id = ?",
                        Long.class,
                        applicant.id());
        List<Member> admins =
                List.of(newAdmin("동시관A"), newAdmin("동시관B"), newAdmin("동시관C"), newAdmin("동시관D"));

        ExecutorService pool = Executors.newFixedThreadPool(admins.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < admins.size(); i++) {
            Member admin = admins.get(i);
            boolean approve = i % 2 == 0;
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                var request =
                                        approve
                                                ? post(
                                                        "/api/admin/verifications/%d/approve"
                                                                .formatted(requestId))
                                                : post("/api/admin/verifications/%d/reject"
                                                                .formatted(requestId))
                                                        .content("{\"reason\":\"UNREADABLE\"}");
                                return mvc.perform(
                                                request.contentType(MediaType.APPLICATION_JSON)
                                                        .header(
                                                                HttpHeaders.AUTHORIZATION,
                                                                "Bearer " + admin.accessToken()))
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
        assertThat(statuses.stream().filter(s -> s == 409)).hasSize(admins.size() - 1);
        // 신청의 결과와 회원 상태가 서로 맞는다(승인이면 ACTIVE, 반려면 REJECTED). 어긋나면 한쪽 처리가 덮어쓴 것이다.
        String requestStatus =
                jdbc.queryForObject(
                        "SELECT status FROM verification_request WHERE id = ?",
                        String.class,
                        requestId);
        String accountStatus =
                jdbc.queryForObject(
                        "SELECT account_status FROM users WHERE id = ?",
                        String.class,
                        applicant.id());
        assertThat(accountStatus)
                .isEqualTo(requestStatus.equals("APPROVED") ? "ACTIVE" : "REJECTED");
        // 처리한 기록도 한 건뿐이다.
        Integer logs =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM admin_audit_log WHERE target_type = 'VERIFICATION_REQUEST' AND target_id = ?",
                        Integer.class,
                        requestId);
        assertThat(logs).isEqualTo(1);
    }
}
