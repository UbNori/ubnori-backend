package com.ubnori.match;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.moderation.Report;
import com.ubnori.moderation.ReportReason;
import com.ubnori.moderation.ReportRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** 관리자가 정지를 처리해 커밋되면 대기열이 정리되는지. 커밋 뒤에 도는 일이라 트랜잭션 없이 돌린다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class SuspensionCleanupIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReportRepository reports;
    @Autowired MatchQueue queue;

    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        userIds.forEach(queue::leave);
        userIds.forEach(id -> jdbc.update("DELETE FROM admin_audit_log WHERE admin_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM report WHERE reporter_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM admin_totp WHERE user_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM user_consent WHERE user_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM users WHERE id = ?", id));
    }

    private Member active(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        userIds.add(member.id());
        jdbc.update("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());
        return member;
    }

    @Test
    void 정지를_처리하면_대기열에서_바로_빠진다() throws Exception {
        Member admin = active("정리관리");
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.id());
        admin = enrollMfa(mvc, admin);
        Member target = active("정리대상");
        Member reporter = active("정리알림");
        long reportId =
                reports.saveAndFlush(
                                Report.builder()
                                        .reporterId(reporter.id())
                                        .targetUserId(target.id())
                                        .gameKey("정리-판")
                                        .reason(ReportReason.BAD_MANNERS)
                                        .build())
                        .getId();
        queue.enqueue(new Waiter(target.id(), 1L, 1000, Instant.now()));
        assertThat(queue.find(target.id())).isPresent();

        mvc.perform(
                        post("/api/admin/reports/" + reportId + "/resolve")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"action\":\"SUSPEND\"}"))
                .andExpect(status().isOk());

        assertThat(queue.find(target.id())).isEmpty();
    }
}
