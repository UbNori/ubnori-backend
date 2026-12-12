package com.ubnori.moderation;

import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.record.GamePlayerRecordRepository;
import com.ubnori.game.record.GameRecordRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ReportApiTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired GameRecordRepository games;
    @Autowired GamePlayerRecordRepository players;

    private Member me;
    private Member other;
    private String gameId;

    @BeforeEach
    void setUp() throws Exception {
        me = active("신고자");
        other = active("상대편");
        gameId = ReportedGames.finished(games, players, me.id(), other.id());
    }

    private Member active(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        changeDirectly("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());
        return member;
    }

    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    private ResultActions report(Member by, String body) throws Exception {
        var request = post("/api/reports").contentType(MediaType.APPLICATION_JSON).content(body);
        if (by != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + by.accessToken());
        }
        return mvc.perform(request);
    }

    private static String body(String game, String reason) {
        return "{\"gameId\":\"%s\",\"reason\":\"%s\"}".formatted(game, reason);
    }

    private int count() {
        em.flush();
        return jdbc.queryForObject("SELECT COUNT(*) FROM report", Integer.class);
    }

    @Test
    void 그_판의_상대를_신고한다() throws Exception {
        report(
                        me,
                        "{\"gameId\":\"%s\",\"reason\":\"OTHER\",\"memo\":\"  욕설 닉네임  \"}"
                                .formatted(gameId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNumber());

        em.flush();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM report");
        assertThat(row)
                .containsEntry("reporter_id", me.id())
                .containsEntry("target_user_id", other.id())
                .containsEntry("game_key", gameId)
                .containsEntry("reason", "OTHER")
                .containsEntry("memo", "욕설 닉네임")
                .containsEntry("status", "OPEN");
        assertThat(row.get("created_at")).isNotNull();
    }

    @Test
    void 상대도_같은_판으로_나를_신고할_수_있다() throws Exception {
        report(me, body(gameId, "BAD_MANNERS")).andExpect(status().isCreated());
        report(other, body(gameId, "CHEATING")).andExpect(status().isCreated());

        assertThat(count()).isEqualTo(2);
    }

    @Test
    void 없는_판과_내가_두지_않은_판은_같은_404다() throws Exception {
        Member third = active("구경꾼");

        for (ResultActions result :
                new ResultActions[] {
                    report(me, body("없는-판", "CHEATING")), report(third, body(gameId, "CHEATING"))
                }) {
            result.andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("REPORT_GAME_NOT_FOUND"));
        }
        assertThat(count()).isZero();
    }

    @Test
    void 같은_판은_한_번만_신고한다() throws Exception {
        report(me, body(gameId, "BAD_MANNERS")).andExpect(status().isCreated());

        report(me, body(gameId, "CHEATING"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REPORT_ALREADY_SUBMITTED"));
        assertThat(count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"memo\":\"   \""})
    void 기타는_설명이_있어야_한다(String memo) throws Exception {
        report(me, "{\"gameId\":\"%s\",\"reason\":\"OTHER\"%s}".formatted(gameId, memo))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.details[0].field").value("memo"));
        assertThat(count()).isZero();
    }

    @Test
    void 잘못된_입력은_400이다() throws Exception {
        report(me, "{\"gameId\":\"%s\"}".formatted(gameId)).andExpect(status().isBadRequest());
        report(me, body("", "CHEATING")).andExpect(status().isBadRequest());
        report(me, body(gameId, "SPAM")).andExpect(status().isBadRequest());
        report(
                        me,
                        "{\"gameId\":\"%s\",\"reason\":\"CHEATING\",\"memo\":\"%s\"}"
                                .formatted(gameId, "가".repeat(501)))
                .andExpect(status().isBadRequest());
        assertThat(count()).isZero();
    }

    @Test
    void 인증을_마친_회원만_신고할_수_있다() throws Exception {
        report(null, body(gameId, "CHEATING")).andExpect(status().isUnauthorized());

        changeDirectly(
                "UPDATE users SET account_status = 'PENDING_VERIFICATION' WHERE id = ?", me.id());
        report(me, body(gameId, "CHEATING"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_REQUIRED"));

        changeDirectly("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", me.id());
        report(me, body(gameId, "CHEATING"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_SUSPENDED"));
        assertThat(count()).isZero();
    }
}
