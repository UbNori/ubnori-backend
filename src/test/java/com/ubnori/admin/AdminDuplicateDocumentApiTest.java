package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.User;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 같은 파일(해시)이 다른 신청에도 쓰였는지 심사 상세에 경고하는 기능을 실제 보안 설정, MySQL로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class AdminDuplicateDocumentApiTest {

    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired SessionFactory sessionFactory;

    private Member admin;
    private University university;

    @BeforeEach
    void setUp() throws Exception {
        university =
                University.builder()
                        .name("중복탐지대학교")
                        .shortName("중복탐")
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        em.flush();
        admin = signupAndLogin(mvc, "중복관리");
        em.flush();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        em.clear();
        university = em.find(University.class, university.getId());
        admin = enrollMfa(mvc, admin);
    }

    // ---- 도우미 ----

    private User user(String nickname) {
        int n = SEQUENCE.incrementAndGet();
        User user = User.builder().email("dup" + n + "@example.com").nickname(nickname).build();
        em.persist(user);
        return user;
    }

    /** 신청을 만든다. 같은 회원의 여러 신청은 하나만 심사 대기일 수 있어서, 이전 신청은 상태를 바꿔 만든다. */
    private VerificationRequest request(User user, String status) {
        VerificationRequest request =
                VerificationRequest.builder()
                        .user(user)
                        .university(university)
                        .academicStatus(AcademicStatus.ENROLLED)
                        .build();
        em.persist(request);
        em.flush();
        em.createNativeQuery("UPDATE verification_request SET status = ?1 WHERE id = ?2")
                .setParameter(1, status)
                .setParameter(2, request.getId())
                .executeUpdate();
        em.refresh(request);
        return request;
    }

    private VerificationDocument document(VerificationRequest request, String sha256) {
        VerificationDocument document =
                VerificationDocument.builder()
                        .verificationRequest(request)
                        .s3Key(
                                "verifications/%d/%s.pdf"
                                        .formatted(request.getUser().getId(), UUID.randomUUID()))
                        .sha256(sha256)
                        .build();
        em.persist(document);
        em.flush();
        return document;
    }

    private ResultActions detail(long requestId) throws Exception {
        return mvc.perform(
                get("/api/admin/verifications/" + requestId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()));
    }

    // ---- 중복 표시 ----

    @Test
    void 다른_회원의_신청에_같은_파일이_있으면_상세에_표시된다() throws Exception {
        VerificationRequest earlier = request(user("먼저낸사람"), "APPROVED");
        VerificationDocument original = document(earlier, HASH_A);
        VerificationRequest current = request(user("나중에낸사람"), "SUBMITTED");
        document(current, HASH_A);

        detail(current.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(1)))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].requestId")
                                .value(earlier.getId()))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].documentId")
                                .value(original.getId()))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].applicantNickname")
                                .value("먼저낸사람"))
                .andExpect(jsonPath("$.data.documents[0].duplicates[0].status").value("APPROVED"))
                .andExpect(jsonPath("$.data.documents[0].duplicates[0].sameApplicant").value(false))
                .andExpect(jsonPath("$.data.documents[0].duplicates[0].submittedAt").isNotEmpty());
    }

    @Test
    void 내용이_다른_파일은_중복이_아니다() throws Exception {
        document(request(user("다른사람"), "APPROVED"), HASH_B);
        VerificationRequest current = request(user("신청자"), "SUBMITTED");
        document(current, HASH_A);

        detail(current.getId()).andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(0)));
    }

    @Test
    void 파기된_문서도_해시가_남아_있어_중복으로_잡힌다() throws Exception {
        VerificationRequest earlier = request(user("오래전신청"), "APPROVED");
        VerificationDocument old = document(earlier, HASH_A);
        em.createNativeQuery("UPDATE verification_document SET purged_at = NOW() WHERE id = ?1")
                .setParameter(1, old.getId())
                .executeUpdate();
        VerificationRequest current = request(user("지금신청"), "SUBMITTED");
        document(current, HASH_A);
        em.clear();

        detail(current.getId())
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(1)))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].requestId")
                                .value(earlier.getId()));
    }

    @Test
    void 같은_회원의_이전_신청과_같은_파일이면_같은_신청자로_표시된다() throws Exception {
        User same = user("재신청자");
        VerificationRequest rejected = request(same, "REJECTED");
        document(rejected, HASH_A);
        VerificationRequest current = request(same, "SUBMITTED");
        document(current, HASH_A);

        detail(current.getId())
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(1)))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].requestId")
                                .value(rejected.getId()))
                .andExpect(jsonPath("$.data.documents[0].duplicates[0].sameApplicant").value(true));
    }

    @Test
    void 같은_신청_안에서_같은_파일을_두_번_붙인_것은_중복으로_보지_않는다() throws Exception {
        VerificationRequest current = request(user("신청자"), "SUBMITTED");
        document(current, HASH_A);
        document(current, HASH_A);

        detail(current.getId())
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(0)))
                .andExpect(jsonPath("$.data.documents[1].duplicates", hasSize(0)));
    }

    @Test
    void 해시가_없는_문서는_비교하지_않는다() throws Exception {
        document(request(user("다른사람"), "APPROVED"), null);
        VerificationRequest current = request(user("신청자"), "SUBMITTED");
        document(current, null);

        detail(current.getId()).andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(0)));
    }

    @Test
    void 문서마다_따로_표시한다() throws Exception {
        VerificationRequest earlier = request(user("먼저"), "APPROVED");
        document(earlier, HASH_A);
        VerificationRequest current = request(user("나중"), "SUBMITTED");
        document(current, HASH_A);
        document(current, HASH_B);

        detail(current.getId())
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(1)))
                .andExpect(jsonPath("$.data.documents[1].duplicates", hasSize(0)));
    }

    @Test
    void 여러_신청에_있으면_최신_순으로_나온다() throws Exception {
        VerificationRequest first = request(user("첫째"), "APPROVED");
        document(first, HASH_A);
        VerificationRequest second = request(user("둘째"), "REJECTED");
        document(second, HASH_A);
        VerificationRequest current = request(user("현재"), "SUBMITTED");
        document(current, HASH_A);

        detail(current.getId())
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(2)))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].applicantNickname").value("둘째"))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[1].applicantNickname")
                                .value("첫째"));
    }

    @Test
    void 같은_파일이_아주_많이_쓰여도_응답은_정해진_개수까지만_준다() throws Exception {
        VerificationRequest crowded = request(user("많이쓴사람"), "REJECTED");
        for (int i = 0; i < DuplicateDocumentFinder.MAX_DUPLICATES + 5; i++) {
            document(crowded, HASH_A);
        }
        VerificationRequest current = request(user("신청자"), "SUBMITTED");
        document(current, HASH_A);

        detail(current.getId())
                .andExpect(
                        jsonPath(
                                "$.data.documents[0].duplicates",
                                hasSize(DuplicateDocumentFinder.MAX_DUPLICATES)));
    }

    @Test
    void 중복_조회는_쿼리_한_번만_추가된다() throws Exception {
        VerificationRequest earlier = request(user("먼저"), "APPROVED");
        document(earlier, HASH_A);
        document(earlier, HASH_B);
        VerificationRequest current = request(user("나중"), "SUBMITTED");
        document(current, HASH_A);
        document(current, HASH_B);
        document(current, "c".repeat(64));
        em.clear();
        Statistics statistics = sessionFactory.getStatistics();
        statistics.clear();

        detail(current.getId()).andExpect(jsonPath("$.data.documents", hasSize(3)));

        // 인증 확인 1 + 관리자의 2단계 인증 등록 여부 1 + 신청 상세 1 + 문서 목록 1 + 중복 조회 1. 문서마다 따로 조회하면 이보다 늘어난다.
        assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(5);
    }

    // ---- 실제 흐름: 서버가 계산한 해시로 잡는다 ----

    @Test
    void 두_회원이_똑같은_파일을_올려_신청하면_서버가_계산한_해시로_중복이_잡힌다() throws Exception {
        byte[] sameBytes = "같은 증명서 파일".getBytes(StandardCharsets.UTF_8);
        Member first = signupAndLogin(mvc, "중복첫째");
        Member second = signupAndLogin(mvc, "중복둘째");
        Member third = signupAndLogin(mvc, "중복셋째");
        applyWith(first, upload(mvc, first, "application/pdf", sameBytes));
        applyWith(second, upload(mvc, second, "application/pdf", sameBytes));
        applyWith(
                third,
                upload(mvc, third, "application/pdf", "다른 파일".getBytes(StandardCharsets.UTF_8)));
        em.flush();
        long firstRequest = requestOf(first);
        long secondRequest = requestOf(second);
        long thirdRequest = requestOf(third);

        // 두 번째로 낸 신청에는 첫 번째 신청이 중복으로 나오고, 첫 번째에도 서로 표시된다.
        detail(secondRequest)
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(1)))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].requestId").value(firstRequest))
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].sameApplicant").value(false));
        detail(firstRequest)
                .andExpect(
                        jsonPath("$.data.documents[0].duplicates[0].requestId")
                                .value(secondRequest));
        // 다른 내용의 파일을 낸 신청에는 경고가 없다.
        detail(thirdRequest).andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(0)));
    }

    @Test
    void 승인_응답에도_중복_정보가_들어_있다() throws Exception {
        VerificationRequest earlier = request(user("먼저낸사람"), "APPROVED");
        document(earlier, HASH_A);
        User applicant = user("신청자");
        VerificationRequest current = request(applicant, "SUBMITTED");
        document(current, HASH_A);
        em.flush();
        jdbc.update(
                "UPDATE users SET account_status = 'UNDER_REVIEW' WHERE id = ?", applicant.getId());
        em.clear();

        mvc.perform(
                        post("/api/admin/verifications/%d/approve".formatted(current.getId()))
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.documents[0].duplicates", hasSize(1)));
    }

    @Test
    void 중복이_있어도_승인이나_반려를_막지_않는다() throws Exception {
        document(request(user("먼저낸사람"), "APPROVED"), HASH_A);
        User applicant = user("신청자");
        VerificationRequest current = request(applicant, "SUBMITTED");
        document(current, HASH_A);
        em.flush();
        jdbc.update(
                "UPDATE users SET account_status = 'UNDER_REVIEW' WHERE id = ?", applicant.getId());
        em.clear();

        mvc.perform(
                        post("/api/admin/verifications/%d/reject".formatted(current.getId()))
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"SUSPECTED_FORGERY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
    }

    private void applyWith(Member member, String key) throws Exception {
        mvc.perform(
                        post("/api/verifications")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"universityId\":%d,\"academicStatus\":\"ENROLLED\",\"documentKeys\":[\"%s\"]}"
                                                .formatted(university.getId(), key)))
                .andExpect(status().isCreated());
    }

    private long requestOf(Member member) {
        return jdbc.queryForObject(
                "SELECT id FROM verification_request WHERE user_id = ?", Long.class, member.id());
    }
}
