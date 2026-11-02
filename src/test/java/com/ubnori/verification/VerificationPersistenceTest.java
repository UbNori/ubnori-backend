package com.ubnori.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.admin.AdminAuditLog;
import com.ubnori.admin.AuditAction;
import com.ubnori.university.University;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.Role;
import com.ubnori.user.User;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class VerificationPersistenceTest {

    private static final String SHA256 =
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;

    @Test
    void 신청과_증명서와_감사_로그를_저장하고_다시_읽는다() {
        User applicant = saveUser("applicant@example.com", "신청자");
        User admin = saveUser("admin@example.com", "관리자");
        VerificationRequest request = saveRequest(applicant, saveUniversity("가나다대학교"));
        VerificationDocument document = persistDocument(request, "verifications/1/cert.pdf");
        AdminAuditLog log =
                AdminAuditLog.builder()
                        .admin(admin)
                        .action(AuditAction.VIEW_DOCUMENT)
                        .targetType("VERIFICATION_DOCUMENT")
                        .targetId(1L)
                        .detail("심사 중 열람")
                        .build();
        em.persist(log);
        em.flush();
        em.clear();

        VerificationRequest foundRequest = em.find(VerificationRequest.class, request.getId());
        VerificationDocument foundDocument = em.find(VerificationDocument.class, document.getId());
        AdminAuditLog foundLog = em.find(AdminAuditLog.class, log.getId());

        assertThat(foundRequest.getStatus()).isEqualTo(VerificationStatus.SUBMITTED);
        assertThat(foundRequest.getAcademicStatus()).isEqualTo(AcademicStatus.ENROLLED);
        assertThat(foundRequest.getRejectReason()).isNull();
        assertThat(foundRequest.getReviewedBy()).isNull();
        assertThat(foundRequest.getCreatedAt()).isNotNull();
        assertThat(foundDocument.getSha256()).isEqualTo(SHA256);
        assertThat(foundDocument.getPurgeAt()).isNull();
        assertThat(foundDocument.getPurgedAt()).isNull();
        assertThat(foundLog.getAction()).isEqualTo(AuditAction.VIEW_DOCUMENT);
        assertThat(foundLog.getCreatedAt()).isNotNull();
    }

    @Test
    void 반려_정보와_파기_일정을_저장한다() {
        User applicant = saveUser("rejected@example.com", "반려자");
        User admin = saveUser("reviewer@example.com", "심사자");
        VerificationRequest request = saveRequest(applicant, saveUniversity("라마바대학교"));
        VerificationDocument document = persistDocument(request, "verifications/2/cert.png");
        em.flush();
        LocalDateTime reviewedAt = LocalDateTime.of(2026, 11, 2, 12, 0);
        LocalDateTime purgeAt = reviewedAt.plusDays(30);
        // 심사·파기 처리는 이후 이슈에서 만들 도메인 로직이 하므로, 여기서는 저장 형식만 확인한다.
        // 시각은 JdbcTemplate이 아니라 Hibernate로 써야 한다. 앱은 Hibernate의 jdbc.time_zone(Asia/Seoul)으로 읽고
        // 쓰는데,
        // JdbcTemplate은 JVM 기본 시간대를 따라 CI(UTC)에서 값이 어긋난다.
        em.createNativeQuery(
                        "UPDATE verification_request SET status = 'REJECTED', reject_reason_code = 'OTHER',"
                                + " reject_reason_memo = '메모', reviewed_by = ?1, reviewed_at = ?2 WHERE id = ?3")
                .setParameter(1, admin.getId())
                .setParameter(2, reviewedAt)
                .setParameter(3, request.getId())
                .executeUpdate();
        em.createNativeQuery("UPDATE verification_document SET purge_at = ?1 WHERE id = ?2")
                .setParameter(1, purgeAt)
                .setParameter(2, document.getId())
                .executeUpdate();
        em.clear();

        VerificationRequest found = em.find(VerificationRequest.class, request.getId());
        VerificationDocument foundDocument = em.find(VerificationDocument.class, document.getId());

        assertThat(found.getStatus()).isEqualTo(VerificationStatus.REJECTED);
        assertThat(found.getRejectReason()).isEqualTo(RejectReason.OTHER);
        assertThat(found.getRejectMemo()).isEqualTo("메모");
        assertThat(found.getReviewedBy().getId()).isEqualTo(admin.getId());
        assertThat(found.getReviewedAt()).isEqualTo(reviewedAt);
        assertThat(foundDocument.getPurgeAt()).isEqualTo(purgeAt);
    }

    @Test
    void 한_회원은_심사_대기_신청을_둘_가질_수_없다() {
        User applicant = saveUser("double@example.com", "중복제출");
        University university = saveUniversity("사아자대학교");
        saveRequest(applicant, university);
        em.flush();

        assertThatThrownBy(
                        () -> {
                            saveRequest(applicant, university);
                            em.flush();
                        })
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void 반려된_뒤에는_같은_회원이_다시_제출할_수_있고_지난_신청은_남는다() {
        User applicant = saveUser("again@example.com", "재제출");
        University university = saveUniversity("차카타대학교");
        VerificationRequest first = saveRequest(applicant, university);
        em.flush();
        jdbc.update(
                "UPDATE verification_request SET status = 'REJECTED' WHERE id = ?", first.getId());
        em.clear();

        saveRequest(em.find(User.class, applicant.getId()), university);
        em.flush();

        Integer total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM verification_request WHERE user_id = ?",
                        Integer.class,
                        applicant.getId());
        assertThat(total).isEqualTo(2);
    }

    @Test
    void 서로_다른_회원은_각자_심사_대기_신청을_가질_수_있다() {
        University university = saveUniversity("파하대학교");
        saveRequest(saveUser("one@example.com", "회원하나"), university);
        saveRequest(saveUser("two@example.com", "회원둘"), university);

        em.flush();
    }

    @Test
    void 같은_S3_키는_두_번_저장할_수_없다() {
        VerificationRequest request =
                saveRequest(saveUser("key@example.com", "키중복"), saveUniversity("가가가대학교"));
        persistDocument(request, "verifications/dup.pdf");
        em.flush();

        assertThatThrownBy(
                        () -> {
                            persistDocument(request, "verifications/dup.pdf");
                            em.flush();
                        })
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void 같은_해시의_파일은_여러_신청에_있을_수_있고_조회로_찾는다() {
        University university = saveUniversity("나나나대학교");
        VerificationRequest a = saveRequest(saveUser("a1@example.com", "해시가"), university);
        VerificationRequest b = saveRequest(saveUser("b1@example.com", "해시나"), university);
        persistDocument(a, "verifications/a.pdf");
        persistDocument(b, "verifications/b.pdf");
        em.flush();

        Integer sameHash =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM verification_document WHERE sha256 = ?",
                        Integer.class,
                        SHA256);

        assertThat(sameHash).isEqualTo(2);
    }

    private VerificationDocument persistDocument(VerificationRequest request, String s3Key) {
        VerificationDocument document =
                VerificationDocument.builder()
                        .verificationRequest(request)
                        .s3Key(s3Key)
                        .sha256(SHA256)
                        .build();
        em.persist(document);
        return document;
    }

    private VerificationRequest saveRequest(User user, University university) {
        VerificationRequest request =
                VerificationRequest.builder()
                        .user(user)
                        .university(university)
                        .academicStatus(AcademicStatus.ENROLLED)
                        .build();
        em.persist(request);
        return request;
    }

    private University saveUniversity(String name) {
        University university =
                University.builder()
                        .name(name)
                        .shortName(name.substring(0, 3))
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        return university;
    }

    private User saveUser(String email, String nickname) {
        User user = User.builder().email(email).nickname(nickname).role(Role.USER).build();
        em.persist(user);
        return user;
    }
}
