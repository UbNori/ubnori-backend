package com.ubnori.verification;

import static com.ubnori.verification.VerificationTestSupport.agreeToAll;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.signupAndLoginWithoutConsent;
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
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** 학적 인증 신청·현황 API를 실제 보안 설정, MySQL, S3Mock으로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class VerificationApplyApiTest {

    private static final byte[] PDF = "%PDF-1.4 재학증명서".getBytes(StandardCharsets.UTF_8);

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired S3Client s3;

    private long universityId;

    @BeforeEach
    void setUp() {
        University university =
                University.builder()
                        .name("신청테스트대학교")
                        .shortName("신청테")
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        em.flush();
        universityId = university.getId();
    }

    /**
     * 심사·정지처럼 아직 만들지 않은 처리를 SQL로 직접 바꾼다. 테스트가 한 트랜잭션이라 Hibernate가 읽어 둔 옛 값을 계속 쓰므로, 바꾸기 전에 저장을 마치고
     * 바꾼 뒤에는 캐시를 비워 서비스가 DB의 새 값을 읽게 한다.
     */
    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    private ResultActions apply(Member member, String body) throws Exception {
        var request =
                post("/api/verifications").contentType(MediaType.APPLICATION_JSON).content(body);
        if (member != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken());
        }
        return mvc.perform(request);
    }

    private ResultActions me(Member member) throws Exception {
        return mvc.perform(
                get("/api/verifications/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken()));
    }

    private String body(long university, String academicStatus, String... keys) {
        String keyList =
                List.of(keys).stream().map(k -> "\"" + k + "\"").collect(Collectors.joining(","));
        return "{\"universityId\":%d,\"academicStatus\":\"%s\",\"documentKeys\":[%s]}"
                .formatted(university, academicStatus, keyList);
    }

    private String accountStatus(Member member) {
        return jdbc.queryForObject(
                "SELECT account_status FROM users WHERE id = ?", String.class, member.id());
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    @Test
    void 신청하면_심사_중이_되고_신청과_파일_해시가_저장된다() throws Exception {
        Member member = signupAndLogin(mvc, "신청");
        String key = upload(mvc, member, "application/pdf", PDF);

        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.accountStatus").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.data.request.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.request.universityId").value(universityId))
                .andExpect(jsonPath("$.data.request.universityName").value("신청테스트대학교"))
                .andExpect(jsonPath("$.data.request.academicStatus").value("ENROLLED"))
                .andExpect(jsonPath("$.data.request.submittedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.request.reviewedAt").isEmpty());

        assertThat(accountStatus(member)).isEqualTo("UNDER_REVIEW");
        // 해시는 클라이언트가 보낸 값이 아니라 서버가 S3에서 파일을 읽어 계산한 값이다.
        String savedHash =
                jdbc.queryForObject(
                        "SELECT d.sha256 FROM verification_document d JOIN verification_request r"
                                + " ON r.id = d.verification_request_id WHERE r.user_id = ?",
                        String.class,
                        member.id());
        assertThat(savedHash).isEqualTo(sha256(PDF));
        Integer notPurgeScheduled =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM verification_document WHERE purge_at IS NULL"
                                + " AND s3_key = ?",
                        Integer.class,
                        key);
        assertThat(notPurgeScheduled).isEqualTo(1);
    }

    @Test
    void 파일을_여러_개_붙여_신청할_수_있다() throws Exception {
        Member member = signupAndLogin(mvc, "여러");
        String pdf = upload(mvc, member, "application/pdf", PDF);
        String png = upload(mvc, member, "image/png", new byte[] {1, 2, 3});

        apply(member, body(universityId, "GRADUATED", pdf, png)).andExpect(status().isCreated());

        Integer documents =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM verification_document d JOIN verification_request r"
                                + " ON r.id = d.verification_request_id WHERE r.user_id = ?",
                        Integer.class,
                        member.id());
        assertThat(documents).isEqualTo(2);
    }

    @Test
    void 신청_전에는_현황의_request가_null이고_신청_뒤에는_내용이_나온다() throws Exception {
        Member member = signupAndLogin(mvc, "현황");

        me(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountStatus").value("PENDING_VERIFICATION"))
                .andExpect(jsonPath("$.data.request").isEmpty());

        apply(
                        member,
                        body(
                                universityId,
                                "ON_LEAVE",
                                upload(mvc, member, "image/jpeg", new byte[] {9})))
                .andExpect(status().isCreated());

        me(member)
                .andExpect(jsonPath("$.data.accountStatus").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.data.request.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.request.academicStatus").value("ON_LEAVE"));
    }

    @Test
    void 필수_약관에_동의하지_않았으면_신청할_수_없다() throws Exception {
        Member member = signupAndLoginWithoutConsent(mvc, "미동의");
        String key = upload(mvc, member, "application/pdf", PDF);

        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.error.code").value("CONSENT_REQUIRED"));
        assertThat(accountStatus(member)).isNotEqualTo("UNDER_REVIEW");

        // 동의하면 같은 파일로 바로 신청된다
        agreeToAll(mvc, member);
        apply(member, body(universityId, "ENROLLED", key)).andExpect(status().isCreated());
    }

    @Test
    void 약관_버전이_올라가_다시_동의하지_않았으면_신청할_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "옛버전");
        changeDirectly(
                "UPDATE user_consent SET version = '1999-01-01' WHERE user_id = ? AND consent_type = 'DOCUMENT_COLLECTION'",
                member.id());
        String key = upload(mvc, member, "application/pdf", PDF);

        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.error.code").value("CONSENT_REQUIRED"));
    }

    @Test
    void 심사_중에는_다시_신청할_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "중복");
        apply(member, body(universityId, "ENROLLED", upload(mvc, member, "application/pdf", PDF)))
                .andExpect(status().isCreated());
        String another = upload(mvc, member, "application/pdf", PDF);

        apply(member, body(universityId, "ENROLLED", another))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_IN_REVIEW"));

        Integer requests =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM verification_request WHERE user_id = ?",
                        Integer.class,
                        member.id());
        assertThat(requests).isEqualTo(1);
    }

    @Test
    void 학교_없이_ACTIVE인_회원은_신청할_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "완료");
        String key = upload(mvc, member, "application/pdf", PDF);
        changeDirectly("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());

        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ALREADY_VERIFIED"));
    }

    @Test
    void 정지된_회원은_신청할_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "정지");
        String key = upload(mvc, member, "application/pdf", PDF);
        changeDirectly("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", member.id());

        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));
    }

    @Test
    void 반려되면_사유가_보이고_새_파일로_다시_신청하면_새_신청이_생기고_지난_신청은_남는다() throws Exception {
        Member member = signupAndLogin(mvc, "반려");
        apply(member, body(universityId, "ENROLLED", upload(mvc, member, "application/pdf", PDF)))
                .andExpect(status().isCreated());
        // 심사(승인·반려) 처리는 이후 이슈에서 만든다. 여기서는 반려된 상태를 직접 만든다.
        Number requestId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_request WHERE user_id = ?",
                        Number.class,
                        member.id());
        changeDirectly(
                "UPDATE verification_request SET status = 'REJECTED', reject_reason_code ="
                        + " 'ISSUE_DATE_EXPIRED', reject_reason_memo = '3개월이 지났습니다' WHERE id = ?",
                requestId);
        changeDirectly("UPDATE users SET account_status = 'REJECTED' WHERE id = ?", member.id());

        me(member)
                .andExpect(jsonPath("$.data.accountStatus").value("REJECTED"))
                .andExpect(jsonPath("$.data.request.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.request.rejectReason").value("ISSUE_DATE_EXPIRED"))
                .andExpect(jsonPath("$.data.request.rejectMemo").value("3개월이 지났습니다"));

        String newKey =
                upload(mvc, member, "application/pdf", "다시 뗀 증명서".getBytes(StandardCharsets.UTF_8));
        apply(member, body(universityId, "ENROLLED", newKey))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.accountStatus").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.data.request.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.request.rejectReason").isEmpty());

        List<String> statuses =
                jdbc.queryForList(
                        "SELECT status FROM verification_request WHERE user_id = ? ORDER BY id",
                        String.class,
                        member.id());
        assertThat(statuses).containsExactly("REJECTED", "SUBMITTED");
    }

    @Test
    void 반려된_신청에_썼던_파일은_다시_쓸_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "재사용");
        String key = upload(mvc, member, "application/pdf", PDF);
        apply(member, body(universityId, "ENROLLED", key)).andExpect(status().isCreated());
        changeDirectly(
                "UPDATE verification_request SET status = 'REJECTED' WHERE user_id = ?",
                member.id());
        changeDirectly("UPDATE users SET account_status = 'REJECTED' WHERE id = ?", member.id());

        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_DOCUMENT"));
    }

    @Test
    void 남의_파일_키는_쓸_수_없다() throws Exception {
        Member owner = signupAndLogin(mvc, "주인");
        Member other = signupAndLogin(mvc, "타인");
        String ownersKey = upload(mvc, owner, "application/pdf", PDF);

        apply(other, body(universityId, "ENROLLED", ownersKey))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_DOCUMENT"));

        assertThat(accountStatus(other)).isEqualTo("PENDING_VERIFICATION");
    }

    @Test
    void 올리지_않은_파일이나_형식이_다른_키는_쓸_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "가짜");
        String neverUploaded =
                "verifications/%d/00000000-0000-0000-0000-000000000000.pdf".formatted(member.id());

        apply(member, body(universityId, "ENROLLED", neverUploaded))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_DOCUMENT"));
        for (String bad :
                new String[] {
                    "../../etc/passwd",
                    "verifications/%d/x.pdf".formatted(member.id()),
                    "https://evil.example/a.pdf"
                }) {
            apply(member, body(universityId, "ENROLLED", bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_DOCUMENT"));
        }
        assertThat(accountStatus(member)).isEqualTo("PENDING_VERIFICATION");
    }

    @Test
    void 허용하지_않는_종류로_저장된_파일은_쓸_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "종류");
        // 업로드 URL을 거치지 않고 저장소에 직접 넣은 경우(서버가 발급한 이름이지만 종류가 다르다)
        String key =
                "verifications/%d/11111111-1111-1111-1111-111111111111.pdf".formatted(member.id());
        s3.putObject(
                b -> b.bucket("ubnori-local").key(key).contentType("text/plain"),
                RequestBody.fromBytes(PDF));

        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_DOCUMENT"));
    }

    @Test
    void 같은_파일_키를_두_번_보낼_수_없다() throws Exception {
        Member member = signupAndLogin(mvc, "겹침");
        String key = upload(mvc, member, "application/pdf", PDF);

        apply(member, body(universityId, "ENROLLED", key, key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_DOCUMENT"));
    }

    @Test
    void 없거나_참여하지_않는_학교는_거절한다() throws Exception {
        Member member = signupAndLogin(mvc, "학교");
        String key = upload(mvc, member, "application/pdf", PDF);

        apply(member, body(999_999L, "ENROLLED", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_UNIVERSITY"));

        changeDirectly("UPDATE university SET active = FALSE WHERE id = ?", universityId);
        apply(member, body(universityId, "ENROLLED", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_UNIVERSITY"));
    }

    @Test
    void 파일이_없거나_너무_많으면_필드_오류로_거절한다() throws Exception {
        Member member = signupAndLogin(mvc, "개수");

        apply(
                        member,
                        "{\"universityId\":%d,\"academicStatus\":\"ENROLLED\",\"documentKeys\":[]}"
                                .formatted(universityId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details[0].field").value("documentKeys"));
        apply(member, body(universityId, "ENROLLED", "a", "b", "c", "d"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details[0].field").value("documentKeys"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"universityId\":1}", "not json"})
    void 필수_값이_빠지거나_본문이_깨지면_거절한다(String body) throws Exception {
        apply(signupAndLogin(mvc, "필수"), body).andExpect(status().isBadRequest());
    }

    @Test
    void 알_수_없는_학적_상태는_거절한다() throws Exception {
        Member member = signupAndLogin(mvc, "학적");

        apply(member, body(universityId, "PROFESSOR", "x")).andExpect(status().isBadRequest());
    }

    @Test
    void 로그인하지_않으면_401() throws Exception {
        apply(null, body(universityId, "ENROLLED", "x")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/verifications/me")).andExpect(status().isUnauthorized());
    }
}
