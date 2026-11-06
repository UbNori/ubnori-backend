package com.ubnori.notification;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.admin.AdminReviewService;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 심사 결과 메일을 실제 보안 설정, MySQL, 비동기 실행으로 확인한다. "커밋된 뒤에만 보낸다"는 규칙은 실제로 커밋되는 상황이어야 볼 수 있어서
 * {@code @Transactional}을 쓰지 않고, 끝나면 만든 데이터를 직접 지운다. 실제로 보내지 않고 받은 메일을 기록하는 발송기로 바꿔 끼운다.
 */
@Import({TestcontainersConfiguration.class, ReviewResultMailIntegrationTest.RecordingConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
// 재시도 대기를 거의 없애 테스트가 오래 기다리지 않게 한다. 횟수는 기본값(3)이다.
@TestPropertySource(
        properties = {
            "ubnori.mail.retry.initial-backoff=1ms",
            "ubnori.mail.retry.backoff-multiplier=1"
        })
class ReviewResultMailIntegrationTest {

    /** 받은 메일을 기록하고, 정해 둔 대로 실패하는 발송기. */
    static class RecordingMailSender implements MailSender {
        final List<MailMessage> delivered = new CopyOnWriteArrayList<>();
        final AtomicInteger attempts = new AtomicInteger();
        volatile int failTimes;
        volatile boolean retryable = true;

        /** 이 걸쇠가 열릴 때까지 발송을 붙잡아 둔다(발송이 요청을 막지 않는지 보기 위해). */
        volatile CountDownLatch gate = new CountDownLatch(0);

        void reset() {
            gate.countDown();
            gate = new CountDownLatch(0);
            delivered.clear();
            attempts.set(0);
            failTimes = 0;
            retryable = true;
        }

        @Override
        public void send(MailMessage message) {
            try {
                // 영원히 기다리지 않는다. 발송이 요청을 막는 잘못된 구현이어도 테스트가 멈추지 않고 실패한다.
                if (!gate.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new MailSendException("걸쇠가 열리지 않았습니다", null, false);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MailSendException("중단됨", e, false);
            }
            if (attempts.incrementAndGet() <= failTimes) {
                throw new MailSendException("일부러 실패", null, retryable);
            }
            delivered.add(message);
        }
    }

    @TestConfiguration
    static class RecordingConfig {
        @Bean
        @Primary
        RecordingMailSender recordingMailSender() {
            return new RecordingMailSender();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UniversityRepository universityRepository;
    @Autowired RecordingMailSender mails;
    @Autowired AdminReviewService reviewService;
    @Autowired TransactionTemplate transactionTemplate;

    private final List<Long> userIds = new ArrayList<>();
    private Long universityId;
    private Member admin;
    private Member applicant;
    private String applicantEmail;
    private long requestId;

    @BeforeEach
    void setUp() throws Exception {
        mails.reset();
        universityId =
                universityRepository
                        .save(
                                University.builder()
                                        .name("메일테스트대학교")
                                        .shortName("메일테")
                                        .primaryColor("#14213D")
                                        .active(true)
                                        .build())
                        .getId();
        admin = signupAndLogin(mvc, "메일관리");
        userIds.add(admin.id());
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        admin = enrollMfa(mvc, admin);

        applicant = signupAndLogin(mvc, "메일신청");
        userIds.add(applicant.id());
        applicantEmail =
                jdbc.queryForObject(
                        "SELECT email FROM users WHERE id = ?", String.class, applicant.id());
        String key =
                upload(mvc, applicant, "application/pdf", "메일".getBytes(StandardCharsets.UTF_8));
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
        requestId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_request WHERE user_id = ?",
                        Long.class,
                        applicant.id());
    }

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
        jdbc.update("DELETE FROM university WHERE id = ?", universityId);
    }

    private int approve() throws Exception {
        return mvc.perform(
                        post("/api/admin/verifications/%d/approve".formatted(requestId))
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private int reject(String body) throws Exception {
        return mvc.perform(
                        post("/api/admin/verifications/%d/reject".formatted(requestId))
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private String accountStatus() {
        return jdbc.queryForObject(
                "SELECT account_status FROM users WHERE id = ?", String.class, applicant.id());
    }

    @Test
    void 승인하면_신청자에게_승인_메일이_간다() throws Exception {
        assertThat(approve()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(10)).until(() -> mails.delivered.size() == 1);
        MailMessage mail = mails.delivered.get(0);
        assertThat(mail.to()).isEqualTo(applicantEmail);
        assertThat(mail.subject()).isEqualTo("[윱놀이] 학적 인증이 승인되었어요");
        assertThat(mail.body()).contains("메일테스트대학교").contains("http://localhost:5173/lobby");
    }

    @Test
    void 반려하면_사유와_관리자_안내가_담긴_반려_메일이_간다() throws Exception {
        assertThat(reject("{\"reason\":\"OTHER\",\"memo\":\"서류가 잘렸어요\"}")).isEqualTo(200);

        await().atMost(Duration.ofSeconds(10)).until(() -> mails.delivered.size() == 1);
        MailMessage mail = mails.delivered.get(0);
        assertThat(mail.to()).isEqualTo(applicantEmail);
        assertThat(mail.subject()).isEqualTo("[윱놀이] 학적 인증이 반려되었어요");
        assertThat(mail.body())
                .contains("관리자 안내: 서류가 잘렸어요")
                .contains("http://localhost:5173/onboarding");
    }

    @Test
    void 메일_발송이_느려도_승인_요청은_기다리지_않고_끝난다() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        mails.gate = release;

        // 발송이 붙잡혀 있는 동안에도 승인 요청은 바로 끝나고 결과가 저장된다.
        long started = System.nanoTime();
        assertThat(approve()).isEqualTo(200);
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(took).isLessThan(Duration.ofSeconds(5));
        assertThat(accountStatus()).isEqualTo("ACTIVE");
        assertThat(mails.delivered).isEmpty();
        release.countDown();
        await().atMost(Duration.ofSeconds(10)).until(() -> mails.delivered.size() == 1);
    }

    @Test
    void 메일을_보내지_못해도_심사_결과는_그대로이고_정해진_횟수까지만_다시_시도한다() throws Exception {
        mails.failTimes = Integer.MAX_VALUE;

        assertThat(approve()).isEqualTo(200);

        // 최대 3번(처음 포함) 시도하고 멈춘다. 더 시도하지 않는다.
        await().atMost(Duration.ofSeconds(10)).until(() -> mails.attempts.get() == 3);
        await().during(Duration.ofMillis(500))
                .atMost(Duration.ofSeconds(3))
                .until(() -> mails.attempts.get() == 3);
        assertThat(mails.delivered).isEmpty();
        assertThat(accountStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void 일시적으로_실패하다가_성공하면_한_통만_간다() throws Exception {
        mails.failTimes = 2;

        assertThat(approve()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(10)).until(() -> mails.delivered.size() == 1);
        assertThat(mails.attempts.get()).isEqualTo(3);
    }

    @Test
    void 다시_보내도_소용없는_오류는_한_번만_시도한다() throws Exception {
        mails.failTimes = Integer.MAX_VALUE;
        mails.retryable = false;

        assertThat(approve()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(10)).until(() -> mails.attempts.get() == 1);
        await().during(Duration.ofMillis(500))
                .atMost(Duration.ofSeconds(3))
                .until(() -> mails.attempts.get() == 1);
        assertThat(accountStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void 이미_처리된_신청을_다시_처리해도_메일은_더_가지_않는다() throws Exception {
        assertThat(approve()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(10)).until(() -> mails.delivered.size() == 1);

        assertThat(approve()).isEqualTo(409);
        assertThat(reject("{\"reason\":\"UNREADABLE\"}")).isEqualTo(409);

        await().during(Duration.ofMillis(700))
                .atMost(Duration.ofSeconds(3))
                .until(() -> mails.delivered.size() == 1);
    }

    @Test
    void 심사가_커밋되지_않고_롤백되면_메일은_나가지_않는다() {
        transactionTemplate.executeWithoutResult(
                tx -> {
                    reviewService.approve(admin.id(), requestId, "127.0.0.1");
                    // 같은 트랜잭션 안에서는 심사가 끝난 것처럼 보이지만, 커밋되지 않고 되돌린다.
                    tx.setRollbackOnly();
                });

        await().during(Duration.ofMillis(800))
                .atMost(Duration.ofSeconds(3))
                .until(() -> mails.attempts.get() == 0);
        assertThat(mails.delivered).isEmpty();
        // 되돌려졌으므로 신청자는 여전히 심사 중이다.
        assertThat(accountStatus()).isEqualTo("UNDER_REVIEW");
    }
}
