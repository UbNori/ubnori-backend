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
import com.ubnori.university.University;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 학적 상태 변경 신청의 심사(#75). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminStatusChangeReviewApiTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;

    private Member admin;
    private Member applicant;
    private long universityId;
    private long requestId;

    @BeforeEach
    void setUp() throws Exception {
        University university =
                University.builder()
                        .name("변경심사대학교")
                        .shortName("변심")
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        em.flush();
        universityId = university.getId();

        admin = signupAndLogin(mvc, "변심관리");
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        admin = enrollMfa(mvc, admin);

        applicant = signupAndLogin(mvc, "변심신청");
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?,"
                        + " academic_status = 'ENROLLED' WHERE id = ?",
                universityId,
                applicant.id());
        applyOnLeave("휴학증명서");
        em.flush();
        requestId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_request WHERE user_id = ?",
                        Long.class,
                        applicant.id());
    }

    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    private void applyOnLeave(String content) throws Exception {
        String key =
                upload(mvc, applicant, "application/pdf", content.getBytes(StandardCharsets.UTF_8));
        mvc.perform(
                        post("/api/verifications")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + applicant.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"universityId\":%d,\"academicStatus\":\"ON_LEAVE\",\"documentKeys\":[\"%s\"]}"
                                                .formatted(universityId, key)))
                .andExpect(status().isCreated());
    }

    private ResultActions act(String action, String body) throws Exception {
        var request =
                post("/api/admin/verifications/%d/%s".formatted(requestId, action))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.content(body);
        }
        return mvc.perform(request);
    }

    private ResultActions adminGet(String url) throws Exception {
        return mvc.perform(
                get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()));
    }

    private Map<String, Object> userRow() {
        em.flush();
        return jdbc.queryForMap(
                "SELECT account_status, university_id, academic_status FROM users WHERE id = ?",
                applicant.id());
    }

    private String requestStatus() {
        em.flush();
        return jdbc.queryForObject(
                "SELECT status FROM verification_request WHERE id = ?", String.class, requestId);
    }

    @Test
    void 변경을_승인하면_학적_상태만_바뀐다() throws Exception {
        act("approve", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.applicant.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.applicant.academicStatus").value("ON_LEAVE"));

        assertThat(userRow())
                .containsEntry("account_status", "ACTIVE")
                .containsEntry("university_id", universityId)
                .containsEntry("academic_status", "ON_LEAVE");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT detail FROM admin_audit_log WHERE target_id = ? AND action ="
                                        + " 'APPROVE_VERIFICATION'",
                                String.class,
                                requestId))
                .isEqualTo("승인: 재학 → 휴학");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM verification_document WHERE"
                                        + " verification_request_id = ? AND purge_at IS NOT NULL",
                                Integer.class,
                                requestId))
                .isEqualTo(1);
    }

    @Test
    void 변경을_반려하면_회원은_그대로이고_다시_신청할_수_있다() throws Exception {
        act("reject", "{\"reason\":\"UNREADABLE\"}").andExpect(status().isOk());

        assertThat(requestStatus()).isEqualTo("REJECTED");
        assertThat(userRow())
                .containsEntry("account_status", "ACTIVE")
                .containsEntry("academic_status", "ENROLLED");
        applyOnLeave("다시 찍은 휴학증명서");
    }

    @Test
    void 목록과_상세는_종류와_지금_상태를_알려준다() throws Exception {
        adminGet("/api/admin/verifications?size=50")
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath(
                                        "$.data.items[?(@.applicantId == %d)].type"
                                                .formatted(applicant.id()))
                                .value("STATUS_CHANGE"));

        adminGet("/api/admin/verifications/" + requestId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.type").value("STATUS_CHANGE"))
                .andExpect(jsonPath("$.data.academicStatus").value("ON_LEAVE"))
                .andExpect(jsonPath("$.data.applicant.academicStatus").value("ENROLLED"));
    }

    @Test
    void 정지된_회원의_변경_신청은_풀릴_때까지_처리할_수_없다() throws Exception {
        changeDirectly(
                "UPDATE users SET account_status = 'SUSPENDED', status_before_suspension ="
                        + " 'ACTIVE' WHERE id = ?",
                applicant.id());

        act("approve", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("APPLICANT_NOT_UNDER_REVIEW"));
        assertThat(requestStatus()).isEqualTo("SUBMITTED");

        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', status_before_suspension = NULL WHERE"
                        + " id = ?",
                applicant.id());

        act("approve", null).andExpect(status().isOk());
    }

    @Test
    void 변경_대기_중에_탈퇴하면_신청이_닫힌다() throws Exception {
        mvc.perform(
                        post("/api/auth/withdraw")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + applicant.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"password\":\"password1\"}"))
                .andExpect(status().isOk());

        assertThat(requestStatus()).isEqualTo("REJECTED");
        adminGet("/api/admin/verifications?size=50")
                .andExpect(
                        jsonPath("$.data.items[?(@.applicantId == %d)]".formatted(applicant.id()))
                                .doesNotExist());
    }
}
