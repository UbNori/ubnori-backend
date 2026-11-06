package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.time.Times;
import com.ubnori.university.University;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationReviewedEvent;
import com.ubnori.verification.VerificationStatus;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 학적 인증 승인·반려를 실제 보안 설정, MySQL, S3Mock으로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class AdminReviewApiTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationEvents events;

    private Member admin;
    private Member applicant;
    private long universityId;
    private long requestId;

    @BeforeEach
    void setUp() throws Exception {
        University university =
                University.builder()
                        .name("심사처리대학교")
                        .shortName("심사처")
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        em.flush();
        universityId = university.getId();

        admin = signupAndLogin(mvc, "심사관리");
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        admin = enrollMfa(mvc, admin);

        applicant = signupAndLogin(mvc, "심사신청");
        String pdf =
                upload(mvc, applicant, "application/pdf", "증명서1".getBytes(StandardCharsets.UTF_8));
        String png = upload(mvc, applicant, "image/png", new byte[] {1, 2, 3});
        apply(applicant, "GRADUATED", pdf, png);
        em.flush();
        requestId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_request WHERE user_id = ?",
                        Long.class,
                        applicant.id());
    }

    // ---- 도우미 ----

    /** SQL로 바꾼 값을 Hibernate가 보게 하려고, 저장을 마치고 바꾼 뒤 캐시를 비운다(한 트랜잭션 테스트라서 필요하다). */
    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    private void apply(Member member, String academicStatus, String... keys) throws Exception {
        String keyList = "\"" + String.join("\",\"", keys) + "\"";
        mvc.perform(
                        post("/api/verifications")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"universityId\":%d,\"academicStatus\":\"%s\",\"documentKeys\":[%s]}"
                                                .formatted(universityId, academicStatus, keyList)))
                .andExpect(status().isCreated());
    }

    private ResultActions approve(Member by, long id) throws Exception {
        return act(by, "/api/admin/verifications/%d/approve".formatted(id), null);
    }

    private ResultActions reject(Member by, long id, String body) throws Exception {
        return act(by, "/api/admin/verifications/%d/reject".formatted(id), body);
    }

    private ResultActions act(Member by, String url, String body) throws Exception {
        var builder = post(url).contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            builder.content(body);
        }
        if (by != null) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + by.accessToken());
        }
        return mvc.perform(builder);
    }

    private Map<String, Object> userRow() {
        em.flush();
        return jdbc.queryForMap(
                "SELECT account_status, university_id, academic_status FROM users WHERE id = ?",
                applicant.id());
    }

    /** 심사 시각. 시각은 JdbcTemplate이 아니라 Hibernate로 읽어야 JVM 시간대(CI는 UTC)에 흔들리지 않는다. */
    private LocalDateTime reviewedAt() {
        em.flush();
        em.clear();
        return em.createQuery(
                        "select r.reviewedAt from VerificationRequest r where r.id = :id",
                        LocalDateTime.class)
                .setParameter("id", requestId)
                .getSingleResult();
    }

    private int auditCount() {
        em.flush();
        // 준비 단계의 2단계 인증 등록 기록(ENABLE_MFA)은 세지 않고, 심사 기록만 센다.
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM admin_audit_log WHERE action IN"
                        + " ('APPROVE_VERIFICATION', 'REJECT_VERIFICATION')",
                Integer.class);
    }

    // ---- 승인 ----

    @Test
    void 승인하면_신청이_승인되고_회원의_학교와_학적_상태가_확정되고_ACTIVE가_된다() throws Exception {
        LocalDateTime before = Times.now().minusSeconds(5);

        approve(admin, requestId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.reviewedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.reviewedBy").isNotEmpty())
                .andExpect(jsonPath("$.data.rejectReason").isEmpty())
                .andExpect(jsonPath("$.data.applicant.accountStatus").value("ACTIVE"));

        Map<String, Object> user = userRow();
        assertThat(user.get("account_status")).isEqualTo("ACTIVE");
        assertThat(((Number) user.get("university_id")).longValue()).isEqualTo(universityId);
        assertThat(user.get("academic_status")).isEqualTo("GRADUATED");
        assertThat(reviewedAt()).isBetween(before, Times.now().plusSeconds(5));
    }

    @Test
    void 처리하면_모든_증명서의_파기일이_심사_30일_뒤로_정해진다() throws Exception {
        approve(admin, requestId).andExpect(status().isOk());

        LocalDateTime reviewedAt = reviewedAt();
        List<LocalDateTime> purgeTimes =
                em.createQuery(
                                "select d.purgeAt from VerificationDocument d where d.verificationRequest.id = :id",
                                LocalDateTime.class)
                        .setParameter("id", requestId)
                        .getResultList();
        assertThat(purgeTimes)
                .hasSize(2)
                .allSatisfy(
                        t ->
                                assertThat(Duration.between(reviewedAt, t))
                                        .isEqualTo(Duration.ofDays(30)));
    }

    @Test
    void 승인하면_감사_기록이_남고_심사_완료_알림이_나간다() throws Exception {
        approve(admin, requestId).andExpect(status().isOk());

        em.flush();
        Map<String, Object> log =
                jdbc.queryForMap(
                        "SELECT admin_id, action, target_type, target_id, detail, ip_address FROM admin_audit_log"
                                + " WHERE action = 'APPROVE_VERIFICATION'");
        assertThat(((Number) log.get("admin_id")).longValue()).isEqualTo(admin.id());
        assertThat(log.get("action")).isEqualTo("APPROVE_VERIFICATION");
        assertThat(log.get("target_type")).isEqualTo("VERIFICATION_REQUEST");
        assertThat(((Number) log.get("target_id")).longValue()).isEqualTo(requestId);
        assertThat(log.get("ip_address")).isEqualTo("127.0.0.1");
        assertThat(events.stream(VerificationReviewedEvent.class))
                .singleElement()
                .satisfies(
                        e -> {
                            assertThat(e.requestId()).isEqualTo(requestId);
                            assertThat(e.userId()).isEqualTo(applicant.id());
                            assertThat(e.result()).isEqualTo(VerificationStatus.APPROVED);
                            assertThat(e.rejectReason()).isNull();
                        });
    }

    // ---- 반려 ----

    @ParameterizedTest
    @EnumSource(
            value = RejectReason.class,
            names = {
                "UNREADABLE",
                "SCHOOL_MISMATCH",
                "WRONG_DOCUMENT_TYPE",
                "ISSUE_DATE_EXPIRED",
                "SUSPECTED_FORGERY"
            })
    void 사유_코드로_반려하면_메모_없이도_된다(RejectReason reason) throws Exception {
        reject(admin, requestId, "{\"reason\":\"%s\"}".formatted(reason))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value(reason.name()))
                .andExpect(jsonPath("$.data.rejectMemo").isEmpty())
                .andExpect(jsonPath("$.data.applicant.accountStatus").value("REJECTED"));

        Map<String, Object> user = userRow();
        assertThat(user.get("account_status")).isEqualTo("REJECTED");
        // 반려는 학교·학적 상태를 확정하지 않는다.
        assertThat(user.get("university_id")).isNull();
        assertThat(user.get("academic_status")).isNull();
    }

    @Test
    void 반려하면_사유와_메모가_저장되고_감사_기록과_알림이_남는다() throws Exception {
        reject(admin, requestId, "{\"reason\":\"OTHER\",\"memo\":\"  서류가 잘렸습니다  \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rejectReason").value("OTHER"))
                .andExpect(jsonPath("$.data.rejectMemo").value("서류가 잘렸습니다"));

        em.flush();
        Map<String, Object> log =
                jdbc.queryForMap(
                        "SELECT action, detail FROM admin_audit_log WHERE action = 'REJECT_VERIFICATION'");
        assertThat(log.get("action")).isEqualTo("REJECT_VERIFICATION");
        assertThat(log.get("detail")).isEqualTo("반려: OTHER");
        assertThat(events.stream(VerificationReviewedEvent.class))
                .singleElement()
                .satisfies(
                        e -> {
                            assertThat(e.result()).isEqualTo(VerificationStatus.REJECTED);
                            assertThat(e.rejectReason()).isEqualTo(RejectReason.OTHER);
                        });
    }

    @Test
    void 반려된_회원은_현황에서_사유를_보고_새_파일로_다시_신청할_수_있다() throws Exception {
        reject(admin, requestId, "{\"reason\":\"ISSUE_DATE_EXPIRED\",\"memo\":\"3개월 초과\"}")
                .andExpect(status().isOk());

        mvc.perform(
                        get("/api/verifications/me")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + applicant.accessToken()))
                .andExpect(jsonPath("$.data.accountStatus").value("REJECTED"))
                .andExpect(jsonPath("$.data.request.rejectReason").value("ISSUE_DATE_EXPIRED"))
                .andExpect(jsonPath("$.data.request.rejectMemo").value("3개월 초과"))
                .andExpect(jsonPath("$.data.request.reviewedAt").isNotEmpty());

        String again =
                upload(mvc, applicant, "application/pdf", "새 증명서".getBytes(StandardCharsets.UTF_8));
        apply(applicant, "ENROLLED", again);

        em.flush();
        List<String> statuses =
                jdbc.queryForList(
                        "SELECT status FROM verification_request WHERE user_id = ? ORDER BY id",
                        String.class,
                        applicant.id());
        assertThat(statuses).containsExactly("REJECTED", "SUBMITTED");
    }

    @Test
    void 사유가_기타이면_설명이_필수이고_오류는_memo_칸에_붙는다() throws Exception {
        for (String body :
                new String[] {
                    "{\"reason\":\"OTHER\"}", "{\"reason\":\"OTHER\",\"memo\":\"   \"}"
                }) {
            reject(admin, requestId, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.error.details[0].field").value("memo"));
        }
        assertThat(userRow().get("account_status")).isEqualTo("UNDER_REVIEW");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"reason\":\"NOT_A_REASON\"}",
                "not json",
                "{\"reason\":\"UNREADABLE\",\"memo\":\"%s\"}"
            })
    void 사유가_없거나_잘못되었거나_메모가_너무_길면_거절한다(String body) throws Exception {
        String tooLong = "가".repeat(501);

        reject(admin, requestId, body.replace("%s", tooLong)).andExpect(status().isBadRequest());

        assertThat(userRow().get("account_status")).isEqualTo("UNDER_REVIEW");
        assertThat(auditCount()).isZero();
    }

    // ---- 이미 처리됨 · 상태 변경 ----

    @Test
    void 이미_처리된_신청은_다시_처리할_수_없고_기록도_알림도_더_생기지_않는다() throws Exception {
        approve(admin, requestId).andExpect(status().isOk());

        approve(admin, requestId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_ALREADY_REVIEWED"));
        reject(admin, requestId, "{\"reason\":\"UNREADABLE\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_ALREADY_REVIEWED"));

        assertThat(auditCount()).isEqualTo(1);
        assertThat(events.stream(VerificationReviewedEvent.class).count()).isEqualTo(1);
        assertThat(userRow().get("account_status")).isEqualTo("ACTIVE");
    }

    @Test
    void 심사_중에_정지된_신청자는_승인으로_되살리지_않고_신청도_대기로_남는다() throws Exception {
        changeDirectly(
                "UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", applicant.id());

        approve(admin, requestId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("APPLICANT_NOT_UNDER_REVIEW"));
        reject(admin, requestId, "{\"reason\":\"UNREADABLE\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("APPLICANT_NOT_UNDER_REVIEW"));

        assertThat(userRow().get("account_status")).isEqualTo("SUSPENDED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM verification_request WHERE id = ?",
                                String.class,
                                requestId))
                .isEqualTo("SUBMITTED");
        assertThat(auditCount()).isZero();
    }

    @Test
    void 없는_신청은_404() throws Exception {
        approve(admin, 999_999L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        reject(admin, 999_999L, "{\"reason\":\"UNREADABLE\"}").andExpect(status().isNotFound());
    }

    // ---- 권한 ----

    @Test
    void 관리자가_아니면_처리할_수_없고_아무것도_바뀌지_않는다() throws Exception {
        Member user = signupAndLogin(mvc, "심사일반");
        changeDirectly("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", user.id());
        Member pendingAdmin = signupAndLogin(mvc, "심사미인증");
        changeDirectly("UPDATE users SET role = 'ADMIN' WHERE id = ?", pendingAdmin.id());
        Member suspendedAdmin = signupAndLogin(mvc, "심사정지");
        changeDirectly(
                "UPDATE users SET account_status = 'SUSPENDED', role = 'ADMIN' WHERE id = ?",
                suspendedAdmin.id());

        approve(null, requestId).andExpect(status().isUnauthorized());
        reject(null, requestId, "{\"reason\":\"UNREADABLE\"}").andExpect(status().isUnauthorized());
        for (Member forbidden : List.of(user, pendingAdmin, suspendedAdmin)) {
            approve(forbidden, requestId).andExpect(status().isForbidden());
            reject(forbidden, requestId, "{\"reason\":\"UNREADABLE\"}")
                    .andExpect(status().isForbidden());
        }

        assertThat(userRow().get("account_status")).isEqualTo("UNDER_REVIEW");
        assertThat(auditCount()).isZero();
    }
}
