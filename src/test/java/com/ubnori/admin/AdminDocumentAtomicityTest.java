package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/**
 * 링크를 만드는 데 실패하면 열람 기록도 남지 않는다는 것을 확인한다. 한 트랜잭션이어야 하는 규칙이라, 테스트가 트랜잭션을 씌우지 않고 실제로 커밋되는 상태에서 본다. 끝나면
 * 만든 데이터를 직접 지운다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminDocumentAtomicityTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UniversityRepository universityRepository;
    @MockitoSpyBean S3Presigner presigner;

    private Long universityId;
    private Long adminId;
    private Long applicantId;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM admin_audit_log WHERE admin_id = ?", adminId);
        jdbc.update(
                "DELETE d FROM verification_document d JOIN verification_request r ON"
                        + " r.id = d.verification_request_id WHERE r.user_id = ?",
                applicantId);
        jdbc.update("DELETE FROM verification_request WHERE user_id = ?", applicantId);
        jdbc.update("DELETE FROM admin_totp WHERE user_id = ?", adminId);
        jdbc.update("DELETE FROM user_consent WHERE user_id IN (?, ?)", adminId, applicantId);
        jdbc.update("DELETE FROM users WHERE id IN (?, ?)", adminId, applicantId);
        jdbc.update("DELETE FROM university WHERE id = ?", universityId);
    }

    @Test
    void 링크_발급이_실패하면_열람_기록도_남지_않고_성공하면_남는다() throws Exception {
        universityId =
                universityRepository
                        .save(
                                University.builder()
                                        .name("원자성테스트대학교")
                                        .shortName("원자성")
                                        .primaryColor("#14213D")
                                        .active(true)
                                        .build())
                        .getId();
        Member admin = signupAndLogin(mvc, "원자관리");
        adminId = admin.id();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?", adminId);
        admin = enrollMfa(mvc, admin);
        Member applicant = signupAndLogin(mvc, "원자신청");
        applicantId = applicant.id();
        String key =
                upload(mvc, applicant, "application/pdf", "원자성".getBytes(StandardCharsets.UTF_8));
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
                        applicantId);
        long documentId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_document WHERE verification_request_id = ?",
                        Long.class,
                        requestId);
        String url = "/api/admin/verifications/%d/documents/%d".formatted(requestId, documentId);

        // 링크를 만드는 단계가 실패하면: 오류 응답이고 기록은 남지 않는다.
        doThrow(SdkClientException.create("서명 실패"))
                .when(presigner)
                .presignGetObject(any(GetObjectPresignRequest.class));
        int failed =
                mvc.perform(
                                get(url).header(
                                                HttpHeaders.AUTHORIZATION,
                                                "Bearer " + admin.accessToken()))
                        .andReturn()
                        .getResponse()
                        .getStatus();
        assertThat(failed).isEqualTo(500);
        assertThat(auditCount()).isZero();

        // 정상으로 돌아오면: 링크가 나가고 기록이 한 건 남는다.
        Mockito.reset(presigner);
        mvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andExpect(status().isOk());
        assertThat(auditCount()).isEqualTo(1);
    }

    private Integer auditCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM admin_audit_log WHERE admin_id = ? AND action = 'VIEW_DOCUMENT'",
                Integer.class,
                adminId);
    }
}
