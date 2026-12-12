package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.record.GamePlayerRecordRepository;
import com.ubnori.game.record.GameRecordRepository;
import com.ubnori.moderation.Report;
import com.ubnori.moderation.ReportReason;
import com.ubnori.moderation.ReportRepository;
import com.ubnori.moderation.ReportedGames;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminReportApiTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReportRepository reports;
    @Autowired GameRecordRepository games;
    @Autowired GamePlayerRecordRepository players;
    @Autowired UniversityRepository universities;

    private Member admin;
    private Member reporter;
    private Member target;
    private String firstGame;
    private long first;
    private long second;

    @BeforeEach
    void setUp() throws Exception {
        admin = signupAndLogin(mvc, "신고관리");
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                admin.id());
        admin = enrollMfa(mvc, admin);
        reporter = active("신고한");
        target = active("당한");
        Long school =
                universities
                        .saveAndFlush(
                                University.builder()
                                        .name("신고대학교")
                                        .shortName("신고")
                                        .primaryColor("#14213D")
                                        .active(true)
                                        .build())
                        .getId();
        changeDirectly("UPDATE users SET university_id = ? WHERE id = ?", school, target.id());

        firstGame = ReportedGames.finished(games, players, reporter.id(), target.id());
        first = report(firstGame, ReportReason.OTHER, "닉네임이 욕설입니다");
        second =
                report(
                        ReportedGames.finished(games, players, target.id(), reporter.id()),
                        ReportReason.CHEATING,
                        null);
        // 저장 순서와 상관없이 만든 시각으로 정렬되는지 보려고 시각을 벌린다
        createdAt(second, LocalDateTime.of(2026, 12, 1, 10, 0));
        createdAt(first, LocalDateTime.of(2026, 12, 2, 10, 0));
    }

    /** JPQL로 넣는다. raw SQL은 jdbc.time_zone 변환을 거치지 않아 JVM 시간대에 따라 읽는 값이 달라진다. */
    private void createdAt(long id, LocalDateTime at) {
        em.createQuery("update Report r set r.createdAt = :at where r.id = :id")
                .setParameter("at", at)
                .setParameter("id", id)
                .executeUpdate();
        em.clear();
    }

    private Member active(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        changeDirectly("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());
        return member;
    }

    private long report(String game, ReportReason reason, String memo) {
        return reports.saveAndFlush(
                        Report.builder()
                                .reporterId(reporter.id())
                                .targetUserId(target.id())
                                .gameKey(game)
                                .reason(reason)
                                .memo(memo)
                                .build())
                .getId();
    }

    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    private ResultActions read(Member by, String uri) throws Exception {
        var request = get(uri);
        if (by != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + by.accessToken());
        }
        return mvc.perform(request);
    }

    private String nickname(Member member) {
        return jdbc.queryForObject(
                "SELECT nickname FROM users WHERE id = ?", String.class, member.id());
    }

    @Test
    void 대기_중인_신고가_오래된_것부터_나온다() throws Exception {
        read(admin, "/api/admin/reports")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.items[0].id").value(second))
                .andExpect(jsonPath("$.data.items[1].id").value(first))
                .andExpect(jsonPath("$.data.items[1].reason").value("OTHER"))
                .andExpect(jsonPath("$.data.items[1].status").value("OPEN"))
                .andExpect(jsonPath("$.data.items[1].reporterNickname").value(nickname(reporter)))
                .andExpect(jsonPath("$.data.items[1].target.userId").value(target.id()))
                .andExpect(jsonPath("$.data.items[1].target.nickname").value(nickname(target)))
                .andExpect(jsonPath("$.data.items[1].target.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.items[1].createdAt").value("2026-12-02T01:00:00Z"))
                // 목록에는 설명을 싣지 않는다
                .andExpect(jsonPath("$.data.items[1].memo").doesNotExist());
    }

    @Test
    void 상태로_거르고_페이지를_나눈다() throws Exception {
        changeDirectly("UPDATE report SET status = 'DISMISSED' WHERE id = ?", second);

        read(admin, "/api/admin/reports?status=DISMISSED")
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(second));
        read(admin, "/api/admin/reports?size=1&page=1")
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items").isEmpty());
        changeDirectly("UPDATE report SET status = 'OPEN' WHERE id = ?", second);
        read(admin, "/api/admin/reports?size=1&page=1")
                .andExpect(jsonPath("$.data.items[0].id").value(first));
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=51", "page=-1", "page=100001", "status=ABC"})
    void 목록의_잘못된_조건은_400이다(String query) throws Exception {
        read(admin, "/api/admin/reports?" + query).andExpect(status().isBadRequest());
    }

    @Test
    void 상세에는_판과_대상의_정보가_있다() throws Exception {
        read(admin, "/api/admin/reports/" + first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memo").value("닉네임이 욕설입니다"))
                .andExpect(jsonPath("$.data.reporterNickname").value(nickname(reporter)))
                .andExpect(jsonPath("$.data.target.userId").value(target.id()))
                .andExpect(jsonPath("$.data.targetSchool").value("신고대학교"))
                .andExpect(jsonPath("$.data.targetReportCount").value(2))
                .andExpect(jsonPath("$.data.game.gameId").value(firstGame))
                .andExpect(jsonPath("$.data.game.mode").value("QUICK"))
                .andExpect(jsonPath("$.data.game.endReason").value("COMPLETED"))
                .andExpect(jsonPath("$.data.game.endedAt").value("2026-12-12T03:00:00Z"))
                .andExpect(jsonPath("$.data.handledByNickname").value((Object) null))
                .andExpect(jsonPath("$.data.handledAt").value((Object) null));
    }

    @Test
    void 없는_신고는_404다() throws Exception {
        read(admin, "/api/admin/reports/999999")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("REPORT_NOT_FOUND"));
    }

    @Test
    void 관리자만_볼_수_있다() throws Exception {
        read(null, "/api/admin/reports").andExpect(status().isUnauthorized());
        read(reporter, "/api/admin/reports")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        read(reporter, "/api/admin/reports/" + first).andExpect(status().isForbidden());

        Member noMfa = signupAndLogin(mvc, "미등록");
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', role = 'ADMIN' WHERE id = ?",
                noMfa.id());
        read(noMfa, "/api/admin/reports")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("MFA_SETUP_REQUIRED"));
    }
}
