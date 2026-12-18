package com.ubnori.auth;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.ActiveGames;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationDocumentRepository;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationRequestRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.web.servlet.MvcResult;

/** 탈퇴 API를 실제 MySQL·Redis로 확인한다. 커밋 뒤에 도는 일이 있어 트랜잭션 없이 돌리고, 만든 데이터는 직접 지운다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class WithdrawalApiTest {

    private static final Pattern REFRESH_COOKIE = Pattern.compile("refresh_token=([^;]*)");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired UniversityRepository universities;
    @Autowired VerificationRequestRepository requests;
    @Autowired VerificationDocumentRepository documents;
    @MockitoSpyBean ActiveGames activeGames;

    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> universityIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        userIds.forEach(
                id -> {
                    jdbc.update(
                            "DELETE FROM verification_document WHERE verification_request_id IN"
                                    + " (SELECT id FROM verification_request WHERE user_id = ?)",
                            id);
                    jdbc.update("DELETE FROM verification_request WHERE user_id = ?", id);
                    jdbc.update("DELETE FROM admin_audit_log WHERE admin_id = ?", id);
                    jdbc.update("DELETE FROM admin_totp WHERE user_id = ?", id);
                    jdbc.update("DELETE FROM user_consent WHERE user_id = ?", id);
                    jdbc.update("DELETE FROM users WHERE id = ?", id);
                });
        universityIds.forEach(id -> jdbc.update("DELETE FROM university WHERE id = ?", id));
    }

    private Member member(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        userIds.add(member.id());
        return member;
    }

    private String emailOf(Member member) {
        return jdbc.queryForObject(
                "SELECT email FROM users WHERE id = ?", String.class, member.id());
    }

    /** 이 회원으로 다시 로그인해 쿠키의 Refresh 토큰을 얻는다(기기 하나를 더 쓰는 셈이다). */
    private String loginRefreshToken(Member member) throws Exception {
        MvcResult result =
                mvc.perform(
                                post("/api/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                        .formatted(emailOf(member))))
                        .andExpect(status().isOk())
                        .andReturn();
        Matcher m = REFRESH_COOKIE.matcher(result.getResponse().getHeader(HttpHeaders.SET_COOKIE));
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private org.springframework.test.web.servlet.ResultActions withdraw(
            Member member, String password, String refreshToken) throws Exception {
        var request =
                post("/api/auth/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"%s\"}".formatted(password));
        if (refreshToken != null) {
            request.cookie(new Cookie("refresh_token", refreshToken));
        }
        return mvc.perform(request);
    }

    private Map<String, Object> row(Member member) {
        return jdbc.queryForMap(
                "SELECT email, nickname, password_hash, account_status, university_id,"
                        + " academic_status FROM users WHERE id = ?",
                member.id());
    }

    @Test
    void 비밀번호를_다시_입력하면_탈퇴하고_개인정보가_지워진다() throws Exception {
        Member member = member("탈퇴성공");
        String refresh = loginRefreshToken(member);

        withdraw(member, "password1", refresh)
                .andExpect(status().isOk())
                .andExpect(
                        header().string(
                                        HttpHeaders.SET_COOKIE,
                                        org.hamcrest.Matchers.containsString("Max-Age=0")));

        Map<String, Object> row = row(member);
        assertThat(row.get("email")).isEqualTo("withdrawn:" + member.id());
        assertThat(row.get("nickname")).isEqualTo("탈퇴한 회원 " + member.id());
        assertThat(row.get("password_hash")).isNull();
        assertThat(row.get("account_status")).isEqualTo("WITHDRAWN");
    }

    @Test
    void 탈퇴하면_받아둔_접근_토큰과_다른_기기의_재발급_토큰이_더_이상_통하지_않는다() throws Exception {
        Member member = member("탈퇴차단");
        String email = emailOf(member);
        String thisDevice = loginRefreshToken(member);
        String otherDevice = loginRefreshToken(member);

        withdraw(member, "password1", thisDevice).andExpect(status().isOk());

        mvc.perform(
                        get("/api/consents/me")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + member.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("refresh_token", otherDevice)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
        mvc.perform(
                        post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                .formatted(email)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void 탈퇴한_이메일로_다시_가입할_수_있다() throws Exception {
        Member member = member("재가입");
        String email = emailOf(member);

        withdraw(member, "password1", null).andExpect(status().isOk());

        MvcResult signup =
                mvc.perform(
                                post("/api/auth/signup")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\",\"nickname\":\"새재가입\"}"
                                                        .formatted(email)))
                        .andExpect(status().isCreated())
                        .andReturn();
        Number newId =
                com.jayway.jsonpath.JsonPath.read(
                        signup.getResponse().getContentAsString(), "$.data.userId");
        userIds.add(newId.longValue());
        assertThat(newId.longValue()).isNotEqualTo(member.id());
    }

    @Test
    void 비밀번호가_틀리면_400이고_아무것도_바뀌지_않는다() throws Exception {
        Member member = member("탈퇴오답");

        withdraw(member, "wrong-password1", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WITHDRAW_PASSWORD_MISMATCH"));

        assertThat(row(member).get("account_status")).isEqualTo("PENDING_VERIFICATION");
        assertThat(row(member).get("email")).isEqualTo(emailOf(member));
    }

    @Test
    void 비밀번호를_비우면_400이다() throws Exception {
        Member member = member("탈퇴공백");

        withdraw(member, "", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void 관리자는_탈퇴할_수_없다() throws Exception {
        Member member = member("탈퇴관리");
        jdbc.update(
                "UPDATE users SET role = 'ADMIN', account_status = 'ACTIVE' WHERE id = ?",
                member.id());

        withdraw(member, "password1", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WITHDRAW_ADMIN_NOT_ALLOWED"));

        assertThat(row(member).get("account_status")).isEqualTo("ACTIVE");
    }

    @Test
    void 진행_중인_판이_있으면_탈퇴할_수_없다() throws Exception {
        Member member = member("탈퇴판중");
        jdbc.update("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());
        doReturn(Optional.of("g1")).when(activeGames).find(member.id());

        withdraw(member, "password1", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WITHDRAW_GAME_IN_PROGRESS"));

        assertThat(row(member).get("account_status")).isEqualTo("ACTIVE");
    }

    @Test
    void 정지된_회원은_접근_규칙이_먼저_막는다() throws Exception {
        Member member = member("탈퇴정지");
        jdbc.update("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", member.id());

        withdraw(member, "password1", null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));

        assertThat(row(member).get("account_status")).isEqualTo("SUSPENDED");
    }

    @Test
    void 심사_대기_신청은_탈퇴하면_반려로_닫히고_관리자_대기_목록에서_빠진다() throws Exception {
        Member member = member("탈퇴심사");
        Member admin = member("탈퇴관리자");
        jdbc.update(
                "UPDATE users SET role = 'ADMIN', account_status = 'ACTIVE' WHERE id = ?",
                admin.id());
        admin = enrollMfa(mvc, admin);
        jdbc.update("UPDATE users SET account_status = 'UNDER_REVIEW' WHERE id = ?", member.id());
        University university =
                universities.save(
                        University.builder()
                                .name("탈퇴테스트대학교-" + UUID.randomUUID())
                                .shortName("탈퇴테")
                                .primaryColor("#14213D")
                                .active(true)
                                .build());
        universityIds.add(university.getId());
        User user = users.findById(member.id()).orElseThrow();
        VerificationRequest request =
                requests.save(
                        VerificationRequest.builder()
                                .user(user)
                                .university(university)
                                .academicStatus(AcademicStatus.ENROLLED)
                                .build());
        VerificationDocument document =
                documents.save(
                        VerificationDocument.builder()
                                .verificationRequest(request)
                                .s3Key(
                                        "verifications/%d/%s.pdf"
                                                .formatted(member.id(), UUID.randomUUID()))
                                .sha256("a".repeat(64))
                                .build());
        String listPath = "/api/admin/verifications?status=SUBMITTED&size=50";
        mvc.perform(
                        get(listPath)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andExpect(
                        jsonPath("$.data.items[?(@.id == %d)]".formatted(request.getId()))
                                .isNotEmpty());

        withdraw(member, "password1", null).andExpect(status().isOk());

        Map<String, Object> closed =
                jdbc.queryForMap(
                        "SELECT status, reject_reason_code, reject_reason_memo, reviewed_by"
                                + " FROM verification_request WHERE id = ?",
                        request.getId());
        assertThat(closed.get("status")).isEqualTo("REJECTED");
        assertThat(closed.get("reject_reason_code")).isEqualTo("OTHER");
        assertThat(closed.get("reject_reason_memo")).isEqualTo("회원 탈퇴");
        assertThat(closed.get("reviewed_by")).isNull();
        Map<String, Object> doc =
                jdbc.queryForMap(
                        "SELECT sha256, purge_at FROM verification_document WHERE id = ?",
                        document.getId());
        assertThat(doc.get("sha256")).isNull();
        assertThat(doc.get("purge_at")).isNotNull();
        mvc.perform(
                        get(listPath)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data.items[?(@.id == %d)]".formatted(request.getId()))
                                .isEmpty());
    }
}
