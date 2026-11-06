package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.User;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 관리자 심사 목록·상세 API를 실제 보안 설정, MySQL로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class AdminVerificationApiTest {

    private static final String LIST = "/api/admin/verifications";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final LocalDateTime BASE = LocalDateTime.of(2026, 11, 1, 9, 0);

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired SessionFactory sessionFactory;

    private Member admin;
    private University university;

    @BeforeEach
    void setUp() throws Exception {
        university = saveUniversity("목록테스트대학교");
        admin = enrollMfa(mvc, memberWith("ACTIVE", "ADMIN"));
    }

    // ---- 도우미 ----

    /** 가입·로그인해 토큰을 받은 뒤 DB에서 상태와 역할을 바꾼다(권한은 요청마다 DB로 판단한다). */
    private Member memberWith(String accountStatus, String role) throws Exception {
        Member member = signupAndLogin(mvc, "심사");
        changeDirectly(
                "UPDATE users SET account_status = ?, role = ? WHERE id = ?",
                accountStatus,
                role,
                member.id());
        return member;
    }

    /** 아직 없는 처리(승인·반려)나 정지를 SQL로 바꾼다. 한 트랜잭션이라 저장을 마치고 바꾼 뒤 캐시를 비운다. */
    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
        // 비운 뒤에는 엔티티가 분리되므로 이후에는 id로 다시 읽어 쓴다.
        university = em.find(University.class, university.getId());
    }

    private University saveUniversity(String name) {
        University u =
                University.builder()
                        .name(name)
                        .shortName(name.substring(0, 3))
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(u);
        em.flush();
        return u;
    }

    /** 접수 시각을 정해 신청을 만든다. 시각은 JdbcTemplate이 아니라 Hibernate로 써서 시간대에 흔들리지 않게 한다. */
    private VerificationRequest request(String nickname, LocalDateTime submittedAt, String status) {
        int n = SEQUENCE.incrementAndGet();
        User user = User.builder().email("list" + n + "@example.com").nickname(nickname).build();
        em.persist(user);
        VerificationRequest request =
                VerificationRequest.builder()
                        .user(user)
                        .university(university)
                        .academicStatus(AcademicStatus.ENROLLED)
                        .build();
        em.persist(request);
        em.flush();
        em.createNativeQuery(
                        "UPDATE verification_request SET created_at = ?1, status = ?2 WHERE id = ?3")
                .setParameter(1, submittedAt)
                .setParameter(2, status)
                .setParameter(3, request.getId())
                .executeUpdate();
        em.clear();
        university = em.find(University.class, university.getId());
        return request;
    }

    private ResultActions listAs(Member member, String query) throws Exception {
        var request = get(LIST + query);
        if (member != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken());
        }
        return mvc.perform(request);
    }

    // ---- 목록 ----

    @Test
    void 심사_대기_신청을_오래된_순으로_준다_다른_상태는_기본으로_빠진다() throws Exception {
        request("셋째", BASE.plusHours(3), "SUBMITTED");
        request("첫째", BASE.plusHours(1), "SUBMITTED");
        request("둘째", BASE.plusHours(2), "SUBMITTED");
        request("승인됨", BASE, "APPROVED");
        request("반려됨", BASE.minusHours(1), "REJECTED");

        listAs(admin, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(
                        jsonPath("$.data.items[*].applicantNickname", contains("첫째", "둘째", "셋째")))
                .andExpect(jsonPath("$.data.items[0].status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.items[0].universityName").value("목록테스트대학교"))
                .andExpect(jsonPath("$.data.items[0].academicStatus").value("ENROLLED"))
                .andExpect(jsonPath("$.data.items[0].submittedAt").isNotEmpty());
    }

    @Test
    void 상태로_거를_수_있다() throws Exception {
        request("대기", BASE, "SUBMITTED");
        request("반려A", BASE.plusHours(2), "REJECTED");
        request("반려B", BASE.plusHours(1), "REJECTED");
        request("승인", BASE, "APPROVED");

        listAs(admin, "?status=REJECTED")
                .andExpect(jsonPath("$.data.items[*].applicantNickname", contains("반려B", "반려A")));
        listAs(admin, "?status=APPROVED").andExpect(jsonPath("$.data.items", hasSize(1)));
    }

    @Test
    void 페이지로_나누어_준다() throws Exception {
        for (int i = 1; i <= 5; i++) {
            request("회원" + i, BASE.plusMinutes(i), "SUBMITTED");
        }

        listAs(admin, "?size=2&page=0")
                .andExpect(jsonPath("$.data.items[*].applicantNickname", contains("회원1", "회원2")))
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(5))
                .andExpect(jsonPath("$.data.totalPages").value(3));
        listAs(admin, "?size=2&page=2")
                .andExpect(jsonPath("$.data.items[*].applicantNickname", contains("회원5")));
        listAs(admin, "?size=2&page=9")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)))
                .andExpect(jsonPath("$.data.totalElements").value(5));
    }

    @Test
    void 접수_시각이_같아도_페이지를_넘기며_순서가_흔들리지_않고_빠지거나_겹치지_않는다() throws Exception {
        for (int i = 1; i <= 5; i++) {
            request("동시" + i, BASE, "SUBMITTED");
        }

        List<String> seen = new java.util.ArrayList<>();
        for (int page = 0; page < 3; page++) {
            String body =
                    listAs(admin, "?size=2&page=" + page)
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            seen.addAll(JsonPath.read(body, "$.data.items[*].applicantNickname"));
        }

        assertThat(seen).containsExactly("동시1", "동시2", "동시3", "동시4", "동시5");
    }

    @Test
    void 목록은_항목마다_따로_조회하지_않는다() throws Exception {
        for (int i = 1; i <= 8; i++) {
            University other = saveUniversity("학교" + i + "대학교");
            university = other;
            request("회원" + i, BASE.plusMinutes(i), "SUBMITTED");
        }
        Statistics statistics = sessionFactory.getStatistics();
        statistics.clear();

        listAs(admin, "?size=20").andExpect(jsonPath("$.data.items", hasSize(8)));

        // 인증 확인(회원 한 번) + 목록 한 번 + 개수 한 번. 신청자·학교를 항목마다 조회하면 8건이면 17건 이상이 된다.
        assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"?size=0", "?size=51", "?page=-1", "?size=abc", "?status=UNKNOWN"})
    void 잘못된_조건은_400(String query) throws Exception {
        listAs(admin, query).andExpect(status().isBadRequest());
    }

    // ---- 상세 ----

    @Test
    void 상세에는_신청자_학교_학적_상태와_증명서_목록이_있다() throws Exception {
        VerificationRequest request = request("신청자", BASE, "SUBMITTED");
        long id = request.getId();
        insertDocument(id, "verifications/1/aaaaaaaa-0000-0000-0000-000000000001.pdf", false);
        insertDocument(id, "verifications/1/aaaaaaaa-0000-0000-0000-000000000002.png", true);

        mvcGet(admin, LIST + "/" + id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.academicStatus").value("ENROLLED"))
                .andExpect(jsonPath("$.data.university.name").value("목록테스트대학교"))
                .andExpect(jsonPath("$.data.applicant.nickname").value("신청자"))
                .andExpect(
                        jsonPath("$.data.applicant.email")
                                .value(org.hamcrest.Matchers.endsWith("@example.com")))
                .andExpect(jsonPath("$.data.applicant.accountStatus").value("PENDING_VERIFICATION"))
                .andExpect(jsonPath("$.data.reviewedBy").isEmpty())
                .andExpect(jsonPath("$.data.documents", hasSize(2)))
                .andExpect(jsonPath("$.data.documents[0].contentType").value("application/pdf"))
                .andExpect(jsonPath("$.data.documents[0].purged").value(false))
                .andExpect(jsonPath("$.data.documents[1].contentType").value("image/png"))
                .andExpect(jsonPath("$.data.documents[1].purged").value(true))
                // 파일 키(저장 위치)는 내려가지 않는다. 열람은 문서 번호로 별도 API를 쓴다.
                .andExpect(jsonPath("$.data.documents[0].s3Key").doesNotExist())
                .andExpect(jsonPath("$.data.documents[0].key").doesNotExist());
    }

    @Test
    void 반려된_신청의_상세에는_심사자와_사유가_있다() throws Exception {
        VerificationRequest request = request("반려대상", BASE, "REJECTED");
        em.createNativeQuery(
                        "UPDATE verification_request SET reject_reason_code = 'SCHOOL_MISMATCH',"
                                + " reject_reason_memo = '다른 학교', reviewed_by = ?1 WHERE id = ?2")
                .setParameter(1, admin.id())
                .setParameter(2, request.getId())
                .executeUpdate();
        em.clear();

        mvcGet(admin, LIST + "/" + request.getId())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value("SCHOOL_MISMATCH"))
                .andExpect(jsonPath("$.data.rejectMemo").value("다른 학교"))
                .andExpect(jsonPath("$.data.reviewedBy").isNotEmpty());
    }

    @Test
    void 없는_신청은_404() throws Exception {
        mvcGet(admin, LIST + "/999999")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    // ---- 접근 권한 ----

    @Test
    void 로그인하지_않으면_401() throws Exception {
        listAs(null, "").andExpect(status().isUnauthorized());
        mvcGet(null, LIST + "/1").andExpect(status().isUnauthorized());
    }

    @Test
    void 일반_회원은_403() throws Exception {
        Member user = memberWith("ACTIVE", "USER");

        listAs(user, "")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        mvcGet(user, LIST + "/1").andExpect(status().isForbidden());
    }

    @Test
    void 인증을_마치지_않은_관리자도_403() throws Exception {
        Member pendingAdmin = memberWith("PENDING_VERIFICATION", "ADMIN");

        listAs(pendingAdmin, "").andExpect(status().isForbidden());
    }

    @Test
    void 정지된_관리자는_정지_사유로_403() throws Exception {
        Member suspendedAdmin = memberWith("SUSPENDED", "ADMIN");

        listAs(suspendedAdmin, "")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));
    }

    private ResultActions mvcGet(Member member, String url) throws Exception {
        var request = get(url);
        if (member != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken());
        }
        return mvc.perform(request);
    }

    private void insertDocument(long requestId, String key, boolean purged) {
        VerificationDocument document =
                VerificationDocument.builder()
                        .verificationRequest(em.getReference(VerificationRequest.class, requestId))
                        .s3Key(key)
                        .sha256("0".repeat(64))
                        .build();
        em.persist(document);
        em.flush();
        if (purged) {
            em.createNativeQuery("UPDATE verification_document SET purged_at = ?1 WHERE id = ?2")
                    .setParameter(1, BASE)
                    .setParameter(2, document.getId())
                    .executeUpdate();
        }
        em.clear();
        university = em.find(University.class, university.getId());
    }
}
