package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.moderation.Report;
import com.ubnori.moderation.ReportReason;
import com.ubnori.moderation.ReportRepository;
import com.ubnori.user.UserSuspendedEvent;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class AdminSanctionApiTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReportRepository reports;
    @Autowired ApplicationEvents events;

    private Member admin;
    private Member reporter;
    private Member target;
    private long reportId;

    @BeforeEach
    void setUp() throws Exception {
        admin = signupAndLogin(mvc, "제재관리");
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        admin = enrollMfa(mvc, admin);
        reporter = active("알린이");
        target = active("대상자");
        reportId = report(target, "판-1");
    }

    private Member active(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        changeDirectly("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());
        return member;
    }

    private long report(Member about, String game) {
        return reports.saveAndFlush(
                        Report.builder()
                                .reporterId(reporter.id())
                                .targetUserId(about.id())
                                .gameKey(game)
                                .reason(ReportReason.BAD_MANNERS)
                                .build())
                .getId();
    }

    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    private ResultActions resolve(Member by, long id, String action) throws Exception {
        return mvc.perform(
                post("/api/admin/reports/" + id + "/resolve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + by.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"%s\"}".formatted(action)));
    }

    private ResultActions unsuspend(Member by, long userId) throws Exception {
        return mvc.perform(
                post("/api/admin/users/" + userId + "/unsuspend")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + by.accessToken()));
    }

    private Map<String, Object> user(Member member) {
        em.flush();
        return jdbc.queryForMap("SELECT * FROM users WHERE id = ?", member.id());
    }

    private Map<String, Object> reportRow(long id) {
        em.flush();
        return jdbc.queryForMap("SELECT * FROM report WHERE id = ?", id);
    }

    private List<Map<String, Object>> audit(String action) {
        em.flush();
        return jdbc.queryForList("SELECT * FROM admin_audit_log WHERE action = ?", action);
    }

    private long suspendedEvents() {
        return events.stream(UserSuspendedEvent.class).count();
    }

    @Test
    void 정지하면_대상은_바로_게임에_들어갈_수_없다() throws Exception {
        resolve(admin, reportId, "SUSPEND")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"))
                .andExpect(jsonPath("$.data.action").value("SUSPEND"))
                .andExpect(jsonPath("$.data.target.accountStatus").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.handledByNickname").isNotEmpty())
                .andExpect(jsonPath("$.data.handledAt").isNotEmpty());

        assertThat(user(target))
                .containsEntry("account_status", "SUSPENDED")
                .containsEntry("status_before_suspension", "ACTIVE");
        assertThat(reportRow(reportId)).containsEntry("handled_by", admin.id());
        assertThat(audit("SUSPEND_USER"))
                .singleElement()
                .satisfies(
                        row ->
                                assertThat(row)
                                        .containsEntry("admin_id", admin.id())
                                        .containsEntry("target_type", "USER")
                                        .containsEntry("target_id", target.id())
                                        .containsEntry("detail", "report=" + reportId)
                                        .containsKey("ip_address"));
        assertThat(suspendedEvents()).isEqualTo(1);
        mvc.perform(
                        get("/api/games/me")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + target.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));
    }

    @Test
    void 닉네임_변경은_임시_닉네임으로_바꾸고_이전_이름을_남긴다() throws Exception {
        String before = (String) user(target).get("nickname");

        resolve(admin, reportId, "RESET_NICKNAME")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("RESET_NICKNAME"));

        String after = (String) user(target).get("nickname");
        assertThat(after).matches("^이용자\\d{6}$");
        assertThat(user(target)).containsEntry("account_status", "ACTIVE");
        assertThat(audit("RESET_NICKNAME"))
                .singleElement()
                .satisfies(
                        row ->
                                assertThat(row.get("detail"))
                                        .isEqualTo(
                                                "report=%d nickname: %s → %s"
                                                        .formatted(reportId, before, after)));
        assertThat(suspendedEvents()).isZero();
    }

    @Test
    void 기각하면_회원은_그대로고_신고만_끝난다() throws Exception {
        String before = (String) user(target).get("nickname");

        resolve(admin, reportId, "DISMISS")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISMISSED"))
                .andExpect(jsonPath("$.data.action").value((Object) null));

        assertThat(user(target))
                .containsEntry("account_status", "ACTIVE")
                .containsEntry("nickname", before);
        assertThat(audit("DISMISS_REPORT"))
                .singleElement()
                .satisfies(
                        row ->
                                assertThat(row)
                                        .containsEntry("target_type", "REPORT")
                                        .containsEntry("target_id", reportId));
        assertThat(suspendedEvents()).isZero();
    }

    @Test
    void 처리한_신고는_다시_처리할_수_없다() throws Exception {
        resolve(admin, reportId, "DISMISS").andExpect(status().isOk());

        resolve(admin, reportId, "SUSPEND")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REPORT_ALREADY_HANDLED"));

        assertThat(user(target)).containsEntry("account_status", "ACTIVE");
    }

    @Test
    void 관리자는_제재할_수_없지만_신고는_기각할_수_있다() throws Exception {
        long aboutAdmin = report(admin, "판-2");

        for (String action : List.of("SUSPEND", "RESET_NICKNAME")) {
            resolve(admin, aboutAdmin, action)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("CANNOT_SANCTION_ADMIN"));
        }
        assertThat(user(admin)).containsEntry("account_status", "ACTIVE");
        resolve(admin, aboutAdmin, "DISMISS").andExpect(status().isOk());
    }

    @Test
    void 탈퇴한_대상은_정지도_닉네임_변경도_할_수_없지만_신고는_기각할_수_있다() throws Exception {
        changeDirectly(
                "UPDATE users SET account_status = 'WITHDRAWN', nickname = ? WHERE id = ?",
                "탈퇴한 회원 " + target.id(),
                target.id());

        for (String action : List.of("SUSPEND", "RESET_NICKNAME")) {
            resolve(admin, reportId, action)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("TARGET_WITHDRAWN"));
        }

        assertThat(user(target))
                .containsEntry("account_status", "WITHDRAWN")
                .containsEntry("nickname", "탈퇴한 회원 " + target.id());
        assertThat(reportRow(reportId)).containsEntry("status", "OPEN");
        assertThat(suspendedEvents()).isZero();
        resolve(admin, reportId, "DISMISS").andExpect(status().isOk());
    }

    @Test
    void 이미_정지된_대상의_신고는_끝내기만_한다() throws Exception {
        resolve(admin, reportId, "SUSPEND").andExpect(status().isOk());
        long again = report(target, "판-2");

        resolve(admin, again, "SUSPEND")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"));

        assertThat(user(target)).containsEntry("status_before_suspension", "ACTIVE");
        assertThat(audit("SUSPEND_USER"))
                .extracting(row -> row.get("detail"))
                .containsExactlyInAnyOrder("report=" + reportId, "report=" + again + " (이미 정지)");
        assertThat(suspendedEvents()).isEqualTo(1);
    }

    @Test
    void 없는_신고와_잘못된_조치는_거절한다() throws Exception {
        resolve(admin, 999999, "DISMISS")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("REPORT_NOT_FOUND"));
        resolve(admin, reportId, "DELETE").andExpect(status().isBadRequest());
        mvc.perform(
                        post("/api/admin/reports/" + reportId + "/resolve")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details[0].field").value("action"));
        assertThat(reportRow(reportId)).containsEntry("status", "OPEN");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "UNDER_REVIEW", "PENDING_VERIFICATION"})
    void 해제하면_정지_전_상태로_돌아온다(String before) throws Exception {
        changeDirectly("UPDATE users SET account_status = ? WHERE id = ?", before, target.id());
        resolve(admin, reportId, "SUSPEND").andExpect(status().isOk());

        unsuspend(admin, target.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(target.id()))
                .andExpect(jsonPath("$.data.accountStatus").value(before));

        assertThat(user(target))
                .containsEntry("account_status", before)
                .containsEntry("status_before_suspension", null);
        assertThat(audit("UNSUSPEND_USER"))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("target_id", target.id()));
    }

    @Test
    void 정지되지_않았거나_없는_회원은_해제할_수_없다() throws Exception {
        unsuspend(admin, target.id())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("USER_NOT_SUSPENDED"));
        unsuspend(admin, 999999)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("USER_NOT_FOUND"));
        assertThat(audit("UNSUSPEND_USER")).isEmpty();
    }

    @Test
    void 일반_회원은_처리할_수_없다() throws Exception {
        resolve(reporter, reportId, "SUSPEND").andExpect(status().isForbidden());
        unsuspend(reporter, target.id()).andExpect(status().isForbidden());

        assertThat(user(target)).containsEntry("account_status", "ACTIVE");
    }
}
