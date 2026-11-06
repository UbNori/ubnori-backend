package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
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

/** 증명서 열람 링크 발급과 열람 기록을 실제 보안 설정, MySQL, S3Mock으로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminDocumentViewApiTest {

    private static final byte[] PDF = "%PDF-1.4 열람할 증명서".getBytes(StandardCharsets.UTF_8);

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private Member admin;
    private long universityId;
    private long requestId;
    private long documentId;

    @BeforeEach
    void setUp() throws Exception {
        University university =
                University.builder()
                        .name("열람테스트대학교")
                        .shortName("열람테")
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        em.flush();
        universityId = university.getId();

        admin = signupAndLogin(mvc, "열람관리");
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        admin = enrollMfa(mvc, admin);

        // 신청자는 실제 흐름(업로드 URL → 파일 올리기 → 신청)으로 신청한다.
        Member applicant = signupAndLogin(mvc, "열람신청");
        String key = upload(mvc, applicant, "application/pdf", PDF);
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
        em.flush();
        requestId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_request WHERE user_id = ?",
                        Long.class,
                        applicant.id());
        documentId =
                jdbc.queryForObject(
                        "SELECT id FROM verification_document WHERE verification_request_id = ?",
                        Long.class,
                        requestId);
    }

    /** SQL로 바꾼 값을 Hibernate가 보게 하려고, 저장을 마치고 바꾼 뒤 캐시를 비운다(한 트랜잭션 테스트라서 필요하다). */
    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    private ResultActions view(Member member, long request, long document) throws Exception {
        var builder = get("/api/admin/verifications/%d/documents/%d".formatted(request, document));
        if (member != null) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken());
        }
        return mvc.perform(builder);
    }

    private List<Map<String, Object>> auditRows() {
        return jdbc.queryForList(
                "SELECT admin_id, action, target_type, target_id, detail, ip_address, created_at"
                        + " FROM admin_audit_log WHERE action = 'VIEW_DOCUMENT' ORDER BY id");
    }

    @Test
    void 관리자는_링크를_받아_실제로_파일을_열_수_있다() throws Exception {
        String body =
                view(admin, requestId, documentId)
                        .andExpect(status().isOk())
                        .andExpect(
                                header().string(
                                                "Cache-Control",
                                                org.hamcrest.Matchers.containsString("no-store")))
                        .andExpect(jsonPath("$.data.contentType").value("application/pdf"))
                        .andExpect(jsonPath("$.data.expiresAt").isNotEmpty())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String url = JsonPath.read(body, "$.data.url");

        assertThat(url).contains("X-Amz-Signature=").contains("X-Amz-Expires=300");
        assertThat(url).contains("response-content-type=application%2Fpdf");
        assertThat(url).contains("response-content-disposition=inline");
        HttpResponse<byte[]> opened =
                http.send(
                        HttpRequest.newBuilder(URI.create(url)).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
        assertThat(opened.statusCode()).isEqualTo(200);
        assertThat(opened.body()).isEqualTo(PDF);
    }

    @Test
    void 링크를_받을_때마다_관리자_IP_시각이_기록된다() throws Exception {
        view(admin, requestId, documentId).andExpect(status().isOk());
        view(admin, requestId, documentId).andExpect(status().isOk());

        List<Map<String, Object>> rows = auditRows();
        assertThat(rows).hasSize(2);
        Map<String, Object> row = rows.get(0);
        assertThat(((Number) row.get("admin_id")).longValue()).isEqualTo(admin.id());
        assertThat(row.get("action")).isEqualTo("VIEW_DOCUMENT");
        assertThat(row.get("target_type")).isEqualTo("VERIFICATION_DOCUMENT");
        assertThat(((Number) row.get("target_id")).longValue()).isEqualTo(documentId);
        assertThat(row.get("detail")).isEqualTo("신청 #" + requestId);
        // MockMvc의 기본 접속 주소
        assertThat(row.get("ip_address")).isEqualTo("127.0.0.1");
        assertThat(row.get("created_at")).isNotNull();
    }

    @Test
    void 다른_신청의_문서_번호나_없는_문서는_404이고_기록도_링크도_없다() throws Exception {
        view(admin, requestId + 1000, documentId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotExist());
        view(admin, requestId, documentId + 1000).andExpect(status().isNotFound());

        assertThat(auditRows()).isEmpty();
    }

    @Test
    void 파기된_문서는_410이고_기록도_링크도_없다() throws Exception {
        em.createNativeQuery("UPDATE verification_document SET purged_at = ?1 WHERE id = ?2")
                .setParameter(1, LocalDateTime.of(2026, 11, 1, 0, 0))
                .setParameter(2, documentId)
                .executeUpdate();
        em.clear();

        view(admin, requestId, documentId)
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_PURGED"))
                .andExpect(jsonPath("$.data").doesNotExist());

        assertThat(auditRows()).isEmpty();
    }

    @Test
    void 관리자가_아니면_링크도_기록도_없다() throws Exception {
        Member user = signupAndLogin(mvc, "열람일반");
        changeDirectly("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", user.id());
        Member pendingAdmin = signupAndLogin(mvc, "열람미인증");
        changeDirectly("UPDATE users SET role = 'ADMIN' WHERE id = ?", pendingAdmin.id());
        Member suspendedAdmin = signupAndLogin(mvc, "열람정지");
        changeDirectly(
                "UPDATE users SET account_status = 'SUSPENDED', role = 'ADMIN' WHERE id = ?",
                suspendedAdmin.id());

        view(null, requestId, documentId).andExpect(status().isUnauthorized());
        view(user, requestId, documentId).andExpect(status().isForbidden());
        view(pendingAdmin, requestId, documentId).andExpect(status().isForbidden());
        view(suspendedAdmin, requestId, documentId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));

        assertThat(auditRows()).isEmpty();
    }
}
