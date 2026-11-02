package com.ubnori.verification;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import java.util.concurrent.atomic.AtomicInteger;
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

/** 업로드 URL 발급 API를 실제 보안 설정, MySQL로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class VerificationUploadApiTest {

    private static final String URL = "/api/verifications/upload-url";
    private static final String VALID_BODY =
            "{\"contentType\":\"application/pdf\",\"sizeBytes\":1000}";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    record Member(long id, String accessToken) {}

    private Member member(String accountStatus) throws Exception {
        int n = SEQUENCE.incrementAndGet();
        String email = "upload" + n + "@example.com";
        mvc.perform(
                        post("/api/auth/signup")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"%s\",\"password\":\"password1\",\"nickname\":\"업로드%d\"}"
                                                .formatted(email, n)))
                .andExpect(status().isCreated());
        String body =
                mvc.perform(
                                post("/api/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                        .formatted(email)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        long id = ((Number) JsonPath.read(body, "$.data.userId")).longValue();
        String token = JsonPath.read(body, "$.data.accessToken");
        // 정지 계정은 로그인할 수 없어서 로그인한 뒤에 상태를 바꾼다.
        jdbc.update("UPDATE users SET account_status = ? WHERE id = ?", accountStatus, id);
        return new Member(id, token);
    }

    private ResultActions requestUrl(Member member, String body) throws Exception {
        var request = post(URL).contentType(MediaType.APPLICATION_JSON).content(body);
        if (member != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken());
        }
        return mvc.perform(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING_VERIFICATION", "UNDER_REVIEW", "REJECTED", "ACTIVE"})
    void 정지되지_않은_회원은_자기_경로로_URL을_받는다(String accountStatus) throws Exception {
        Member member = member(accountStatus);

        requestUrl(member, VALID_BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(
                        jsonPath("$.data.key")
                                .value(
                                        org.hamcrest.Matchers.startsWith(
                                                "verifications/" + member.id() + "/")))
                .andExpect(jsonPath("$.data.key").value(org.hamcrest.Matchers.endsWith(".pdf")))
                .andExpect(
                        jsonPath("$.data.uploadUrl")
                                .value(org.hamcrest.Matchers.containsString("X-Amz-Signature=")))
                .andExpect(jsonPath("$.data.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.data.headers['Content-Type']").value("application/pdf"));
    }

    @Test
    void 로그인하지_않으면_401() throws Exception {
        requestUrl(null, VALID_BODY)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void 정지된_회원은_403() throws Exception {
        requestUrl(member("SUSPENDED"), VALID_BODY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "text/plain",
                "application/zip",
                "image/gif",
                "application/pdf; x=1",
                "PDF",
                ""
            })
    void 허용하지_않는_종류는_contentType_오류로_거절한다(String contentType) throws Exception {
        requestUrl(
                        member("PENDING_VERIFICATION"),
                        "{\"contentType\":\"%s\",\"sizeBytes\":1000}".formatted(contentType))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.details[0].field").value("contentType"));
    }

    @ParameterizedTest
    @ValueSource(longs = {10_485_761L, 1_000_000_000L})
    void 파일이_10MB를_넘으면_sizeBytes_오류로_거절한다(long size) throws Exception {
        requestUrl(
                        member("PENDING_VERIFICATION"),
                        "{\"contentType\":\"image/png\",\"sizeBytes\":%d}".formatted(size))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details[0].field").value("sizeBytes"))
                .andExpect(jsonPath("$.error.details[0].reason").value("파일은 10MB 이하여야 합니다."));
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    void 빈_파일이나_음수_크기는_거절한다(long size) throws Exception {
        requestUrl(
                        member("PENDING_VERIFICATION"),
                        "{\"contentType\":\"image/png\",\"sizeBytes\":%d}".formatted(size))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details[0].field").value("sizeBytes"));
    }

    @Test
    void 정확히_10MB는_허용한다() throws Exception {
        requestUrl(
                        member("PENDING_VERIFICATION"),
                        "{\"contentType\":\"image/jpeg\",\"sizeBytes\":10485760}")
                .andExpect(status().isOk());
    }

    @Test
    void 필드가_빠지거나_본문이_깨지면_거절한다() throws Exception {
        Member member = member("PENDING_VERIFICATION");

        requestUrl(member, "{}").andExpect(status().isBadRequest());
        requestUrl(member, "{\"contentType\":\"image/png\",\"sizeBytes\":\"크다\"}")
                .andExpect(status().isBadRequest());
        requestUrl(member, "not json").andExpect(status().isBadRequest());
    }
}
