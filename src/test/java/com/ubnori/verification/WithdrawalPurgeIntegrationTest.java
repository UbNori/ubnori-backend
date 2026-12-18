package com.ubnori.verification;

import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.time.Times;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.UserRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/** 탈퇴하면 증명서 파일이 S3에서 지워지고, S3가 실패해도 탈퇴는 유지되며 파기 배치가 이어 지우는지. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class WithdrawalPurgeIntegrationTest {

    private static final String BUCKET = "ubnori-local";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired UniversityRepository universities;
    @Autowired VerificationRequestRepository requests;
    @Autowired VerificationDocumentRepository documents;
    @Autowired DocumentPurger purger;
    @MockitoSpyBean S3Client s3;

    private Member member;
    private Long universityId;
    private VerificationDocument document;

    @BeforeEach
    void setUp() throws Exception {
        reset(s3);
        member = signupAndLogin(mvc, "탈퇴파기");
        University university =
                universities.save(
                        University.builder()
                                .name("탈퇴파기대학교-" + UUID.randomUUID())
                                .shortName("탈퇴파")
                                .primaryColor("#14213D")
                                .active(true)
                                .build());
        universityId = university.getId();
        VerificationRequest request =
                requests.save(
                        VerificationRequest.builder()
                                .user(users.findById(member.id()).orElseThrow())
                                .university(university)
                                .academicStatus(AcademicStatus.ENROLLED)
                                .build());
        String key = "verifications/%d/%s.pdf".formatted(member.id(), UUID.randomUUID());
        s3.putObject(b -> b.bucket(BUCKET).key(key), RequestBody.fromString("증명서"));
        document =
                documents.save(
                        VerificationDocument.builder()
                                .verificationRequest(request)
                                .s3Key(key)
                                .sha256("a".repeat(64))
                                .build());
    }

    @AfterEach
    void cleanUp() {
        jdbc.update(
                "DELETE FROM verification_document WHERE verification_request_id IN"
                        + " (SELECT id FROM verification_request WHERE user_id = ?)",
                member.id());
        jdbc.update("DELETE FROM verification_request WHERE user_id = ?", member.id());
        jdbc.update("DELETE FROM user_consent WHERE user_id = ?", member.id());
        jdbc.update("DELETE FROM users WHERE id = ?", member.id());
        jdbc.update("DELETE FROM university WHERE id = ?", universityId);
    }

    private void withdraw() throws Exception {
        mvc.perform(
                        post("/api/auth/withdraw")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"password\":\"password1\"}"))
                .andExpect(status().isOk());
    }

    private boolean existsInS3() {
        try {
            s3.headObject(b -> b.bucket(BUCKET).key(document.getS3Key()));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    private LocalDateTime purgedAt() {
        return jdbc.queryForObject(
                "SELECT purged_at FROM verification_document WHERE id = ?",
                LocalDateTime.class,
                document.getId());
    }

    @Test
    void 탈퇴하면_증명서_파일이_S3에서_바로_지워진다() throws Exception {
        assertThat(existsInS3()).isTrue();

        withdraw();

        assertThat(existsInS3()).isFalse();
        assertThat(purgedAt()).isNotNull();
    }

    @Test
    void S3_삭제가_실패해도_탈퇴는_성공하고_파일은_다음_배치가_지운다() throws Exception {
        doThrow(new IllegalStateException("S3 장애"))
                .when(s3)
                .deleteObject(
                        argThat((DeleteObjectRequest r) -> document.getS3Key().equals(r.key())));

        withdraw();

        assertThat(
                        jdbc.queryForObject(
                                "SELECT account_status FROM users WHERE id = ?",
                                String.class,
                                member.id()))
                .isEqualTo("WITHDRAWN");
        assertThat(existsInS3()).isTrue();
        assertThat(purgedAt()).isNull();

        reset(s3);
        purger.purgeDue(Times.now());

        assertThat(existsInS3()).isFalse();
        assertThat(purgedAt()).isNotNull();
    }
}
