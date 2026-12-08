package com.ubnori.ranking;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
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

/** 개인 랭킹 API를 실제 보안 설정과 DB로 확인한다. DB는 테스트가 끝나면 되돌아간다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RankingControllerTest {

    private static final String URL = "/api/rankings/users";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired UniversityRepository universities;

    private University schoolA;
    private University schoolB;
    private Member a;
    private Member b;
    private Member c;
    private Member d;

    @BeforeEach
    void setUp() throws Exception {
        // 다른 데이터는 대상에서 뺀다(되돌아간다).
        jdbc.update("UPDATE users SET rated_games = 0");
        schoolA = school("랭킹가대");
        schoolB = school("랭킹나대");
        a = member("rankA", schoolA, 1100, 2);
        b = member("rankB", schoolB, 1050, 2);
        c = member("rankC", schoolA, 1050, 2);
        d = member("rankD", schoolB, 900, 2);
    }

    @Test
    void 점수_순이고_동점은_같은_순위다() throws Exception {
        call(a, URL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ranking.items[*].rank", contains(1, 2, 2, 4)))
                .andExpect(
                        jsonPath(
                                "$.data.ranking.items[*].nickname",
                                contains(nickname(a), nickname(b), nickname(c), nickname(d))))
                .andExpect(jsonPath("$.data.ranking.items[0].mmr").value(1100))
                .andExpect(jsonPath("$.data.ranking.items[0].games").value(2))
                .andExpect(jsonPath("$.data.ranking.items[0].university.id").value(schoolA.getId()))
                .andExpect(jsonPath("$.data.me.rank").value(1))
                .andExpect(jsonPath("$.data.me.mmr").value(1100))
                .andExpect(jsonPath("$.data.me.games").value(2));
        call(c, URL).andExpect(jsonPath("$.data.me.rank").value(2));
        call(d, URL).andExpect(jsonPath("$.data.me.rank").value(4));
    }

    @Test
    void 페이지가_나뉘어도_순위가_이어진다() throws Exception {
        call(a, URL + "?size=2&page=0")
                .andExpect(jsonPath("$.data.ranking.items[*].rank", contains(1, 2)))
                .andExpect(
                        jsonPath(
                                "$.data.ranking.items[*].nickname",
                                contains(nickname(a), nickname(b))))
                .andExpect(jsonPath("$.data.ranking.totalElements").value(4));
        call(a, URL + "?size=2&page=1")
                .andExpect(jsonPath("$.data.ranking.items[*].rank", contains(2, 4)))
                .andExpect(
                        jsonPath(
                                "$.data.ranking.items[*].nickname",
                                contains(nickname(c), nickname(d))))
                .andExpect(jsonPath("$.data.ranking.totalPages").value(2));
    }

    @Test
    void 판이_없거나_ACTIVE가_아니면_빠진다() throws Exception {
        member("rankE", schoolA, 2000, 0);
        Member suspended = member("rankF", schoolA, 2000, 3);
        jdbc.update("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", suspended.id());

        call(a, URL)
                .andExpect(jsonPath("$.data.ranking.totalElements").value(4))
                .andExpect(jsonPath("$.data.ranking.items[0].nickname").value(nickname(a)))
                .andExpect(jsonPath("$.data.me.rank").value(1));
    }

    @Test
    void 교내_순위는_내_학교_안에서_센다() throws Exception {
        call(c, URL + "?scope=school")
                .andExpect(jsonPath("$.data.ranking.items[*].rank", contains(1, 2)))
                .andExpect(
                        jsonPath(
                                "$.data.ranking.items[*].nickname",
                                contains(nickname(a), nickname(c))))
                .andExpect(jsonPath("$.data.ranking.totalElements").value(2))
                .andExpect(jsonPath("$.data.me.rank").value(2));
        call(d, URL + "?scope=school").andExpect(jsonPath("$.data.me.rank").value(2));
    }

    @Test
    void 학교가_없으면_교내_순위는_비어_있다() throws Exception {
        Member none = member("rankG", null, 1000, 1);

        call(none, URL + "?scope=school")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ranking.items", empty()))
                .andExpect(jsonPath("$.data.ranking.totalElements").value(0))
                .andExpect(jsonPath("$.data.me.rank").value(nullValue()))
                .andExpect(jsonPath("$.data.me.mmr").value(1000));
        // 전체 랭킹에는 학교 없이 오른다.
        call(none, URL)
                .andExpect(jsonPath("$.data.me.rank").value(4))
                .andExpect(jsonPath("$.data.ranking.items[3].university").value(nullValue()));
    }

    @Test
    void 아직_대상이_아니면_내_순위만_null이다() throws Exception {
        Member fresh = member("rankE", schoolA, 2000, 0);

        call(fresh, URL)
                .andExpect(jsonPath("$.data.me.rank").value(nullValue()))
                .andExpect(jsonPath("$.data.me.mmr").value(2000))
                .andExpect(jsonPath("$.data.me.games").value(0));
    }

    @Test
    void 차단한_학교의_심볼은_null이다() throws Exception {
        jdbc.update(
                "UPDATE university SET symbol_key = 'symbols/0123456789abcdef.png' WHERE id IN (?, ?)",
                schoolA.getId(),
                schoolB.getId());
        jdbc.update("UPDATE university SET symbol_blocked = TRUE WHERE id = ?", schoolB.getId());
        em.clear();

        call(a, URL)
                .andExpect(jsonPath("$.data.ranking.items[0].university.symbolUrl").isString())
                .andExpect(
                        jsonPath("$.data.ranking.items[1].university.symbolUrl")
                                .value(nullValue()));
    }

    @Test
    void 잘못된_값은_400이고_로그인과_인증이_필요하다() throws Exception {
        for (String query :
                new String[] {
                    "scope=x", "scope=ALL", "page=-1", "page=2147483647", "size=0", "size=51"
                }) {
            call(a, URL + "?" + query).andExpect(status().isBadRequest());
        }
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        Member pending = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "rankP");
        call(pending, URL).andExpect(status().isForbidden());
    }

    private ResultActions call(Member member, String url) throws Exception {
        return mvc.perform(get(url).header("Authorization", "Bearer " + member.accessToken()));
    }

    private String nickname(Member member) {
        return jdbc.queryForObject(
                "SELECT nickname FROM users WHERE id = ?", String.class, member.id());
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

    private Member member(String prefix, University school, int mmr, int ratedGames)
            throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, prefix);
        em.flush();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?, mmr = ?,"
                        + " rated_games = ? WHERE id = ?",
                school == null ? null : school.getId(),
                mmr,
                ratedGames,
                member.id());
        em.clear();
        return member;
    }
}
