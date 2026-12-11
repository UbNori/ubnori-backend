package com.ubnori.ranking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.time.Times;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 학교 랭킹 API를 실제 보안 설정과 DB로 확인한다. 순위 자격은 3판으로 줄여 둔다. DB는 테스트가 끝나면 되돌아간다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        properties = {
            "ubnori.ranking.school.week-min-games=3",
            "ubnori.ranking.school.season-min-games=3"
        })
@AutoConfigureMockMvc
@Transactional
class UniversityRankingControllerTest {

    private static final String URL = "/api/rankings/universities";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired UniversityRepository universities;
    @Autowired Seasons seasons;

    private LocalDateTime now;
    private LocalDate weekStart;
    private LocalDate seasonStart;
    private Member viewer;
    private University home;

    @BeforeEach
    void setUp() throws Exception {
        now = Times.now();
        weekStart = Periods.weekStart(now);
        seasonStart = seasons.at(now).getStartsAt().toLocalDate();
        home = school("순위본교");
        viewer = member("rkv", home);
    }

    @Test
    void 승률_순이고_승률과_판_수가_같으면_같은_순위이며_다음_순위는_건너뛴다() throws Exception {
        University p = school("순위가");
        University q = school("순위나");
        University r = school("순위다");
        season(p, 3, 1);
        season(q, 3, 1);
        season(r, 2, 2);

        call(URL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ranking[*].rank", contains(1, 1, 3)))
                .andExpect(
                        jsonPath(
                                "$.data.ranking[*].university.id",
                                contains(
                                        p.getId().intValue(),
                                        q.getId().intValue(),
                                        r.getId().intValue())));
    }

    @Test
    void 승률이_같으면_판_수가_많은_쪽이_위다() throws Exception {
        University few = school("순위소");
        University many = school("순위다수");
        season(few, 3, 1);
        season(many, 6, 2);

        call(URL)
                .andExpect(
                        jsonPath(
                                "$.data.ranking[*].university.id",
                                contains(many.getId().intValue(), few.getId().intValue())))
                .andExpect(jsonPath("$.data.ranking[*].rank", contains(1, 2)));
    }

    @Test
    void 자격_미달인_학교는_순위가_없고_자격_있는_학교보다_아래다() throws Exception {
        University qualified = school("순위자격");
        University perfect = school("순위백");
        University zero = school("순위영");
        season(qualified, 1, 3); // 25%지만 4판이라 자격이 있다
        season(perfect, 1, 0); // 100%지만 1판
        season(zero, 0, 2);

        call(URL)
                .andExpect(
                        jsonPath(
                                "$.data.ranking[*].university.id",
                                contains(
                                        qualified.getId().intValue(),
                                        perfect.getId().intValue(),
                                        zero.getId().intValue())))
                .andExpect(jsonPath("$.data.ranking[0].rank").value(1))
                .andExpect(jsonPath("$.data.ranking[1].rank").value(nullValue()))
                .andExpect(jsonPath("$.data.ranking[2].rank").value(nullValue()))
                .andExpect(jsonPath("$.data.ranking[1].winRate").value(1.0));
    }

    @Test
    void 승률은_소수_넷째_자리까지_반올림한다() throws Exception {
        season(school("순위삼분"), 2, 1);

        call(URL)
                .andExpect(jsonPath("$.data.ranking[0].winRate").value(0.6667))
                .andExpect(jsonPath("$.data.ranking[0].games").value(3))
                .andExpect(jsonPath("$.data.ranking[0].wins").value(2))
                .andExpect(jsonPath("$.data.ranking[0].losses").value(1));
    }

    @Test
    void me는_내_학교의_항목이고_학교가_없거나_기록이_없으면_null이다() throws Exception {
        season(home, 2, 2);
        season(school("순위타교"), 3, 0);

        call(URL)
                .andExpect(jsonPath("$.data.me.university.id").value(home.getId()))
                .andExpect(jsonPath("$.data.me.rank").value(2))
                .andExpect(jsonPath("$.data.me.games").value(4));
        // 내 학교에 이번 주 기록은 없다.
        call(URL + "?period=week").andExpect(jsonPath("$.data.me").value(nullValue()));
        Member none = member("rkn", null);
        call(none, URL).andExpect(jsonPath("$.data.me").value(nullValue()));
    }

    @Test
    void 주간과_시즌은_각자의_기간_행만_본다() throws Exception {
        University school = school("순위기간");
        week(school, weekStart, 3, 0);
        week(school, weekStart.minusWeeks(1), 0, 9); // 지난주는 나오지 않는다
        season(school, 5, 5);

        call(URL + "?period=week")
                .andExpect(jsonPath("$.data.period.kind").value("WEEK"))
                .andExpect(jsonPath("$.data.period.minGames").value(3))
                .andExpect(
                        jsonPath("$.data.period.start")
                                .value(Times.toInstant(weekStart.atStartOfDay()).toString()))
                .andExpect(
                        jsonPath("$.data.period.end")
                                .value(
                                        Times.toInstant(weekStart.plusDays(7).atStartOfDay())
                                                .toString()))
                .andExpect(jsonPath("$.data.ranking[0].wins").value(3))
                .andExpect(jsonPath("$.data.ranking[0].losses").value(0));
        call(URL + "?period=season")
                .andExpect(jsonPath("$.data.period.kind").value("SEASON"))
                .andExpect(jsonPath("$.data.ranking[0].wins").value(5))
                .andExpect(jsonPath("$.data.ranking[0].losses").value(5));
        // 기본은 시즌이다.
        call(URL).andExpect(jsonPath("$.data.period.kind").value("SEASON"));
    }

    @Test
    void 시즌_행이_아직_없으면_빈_목록이고_시즌을_만들지_않는다() throws Exception {
        jdbc.update("DELETE FROM season");
        Periods.Quarter quarter = Periods.quarterOf(now);

        call(URL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ranking", empty()))
                .andExpect(jsonPath("$.data.me").value(nullValue()))
                .andExpect(
                        jsonPath("$.data.period.start")
                                .value(Times.toInstant(quarter.startsAt()).toString()))
                .andExpect(
                        jsonPath("$.data.period.end")
                                .value(Times.toInstant(quarter.endsAt()).toString()));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM season", Integer.class)).isZero();
    }

    @Test
    void 차단한_학교의_심볼은_null이다() throws Exception {
        University shown = school("순위심볼");
        University blocked = school("순위차단");
        season(shown, 3, 0);
        season(blocked, 2, 1);
        jdbc.update(
                "UPDATE university SET symbol_key = 'symbols/0123456789abcdef.png' WHERE id IN (?, ?)",
                shown.getId(),
                blocked.getId());
        jdbc.update("UPDATE university SET symbol_blocked = TRUE WHERE id = ?", blocked.getId());
        em.clear();

        call(URL)
                .andExpect(jsonPath("$.data.ranking[0].university.symbolUrl").isString())
                .andExpect(jsonPath("$.data.ranking[1].university.symbolUrl").value(nullValue()));
    }

    @Test
    void 잘못된_기간은_400이고_로그인과_인증이_필요하다() throws Exception {
        for (String query :
                new String[] {
                    "period=year", "period=SEASON", "period=weeks", "period=season,week"
                }) {
            call(URL + "?" + query).andExpect(status().isBadRequest());
        }
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        Member pending = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "rkp");
        call(pending, URL).andExpect(status().isForbidden());
    }

    private void season(University school, int wins, int losses) {
        score(school, PeriodKind.SEASON, seasonStart, wins, losses);
    }

    private void week(University school, LocalDate start, int wins, int losses) {
        score(school, PeriodKind.WEEK, start, wins, losses);
    }

    private void score(University school, PeriodKind kind, LocalDate start, int wins, int losses) {
        jdbc.update(
                "INSERT INTO university_score (university_id, period_kind, period_start, wins, losses)"
                        + " VALUES (?, ?, ?, ?, ?)",
                school.getId(),
                kind.name(),
                start,
                wins,
                losses);
    }

    private ResultActions call(String url) throws Exception {
        return call(viewer, url);
    }

    private ResultActions call(Member member, String url) throws Exception {
        return mvc.perform(get(url).header("Authorization", "Bearer " + member.accessToken()));
    }

    private University school(String name) {
        University university =
                universities.save(
                        University.builder()
                                .name(name)
                                .shortName(name)
                                .primaryColor("#123456")
                                .active(true)
                                .build());
        em.flush();
        return university;
    }

    private Member member(String prefix, University school) throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, prefix);
        em.flush();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ? WHERE id = ?",
                school == null ? null : school.getId(),
                member.id());
        em.clear();
        return member;
    }
}
