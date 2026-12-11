package com.ubnori.game.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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

/** 게임 기록 조회 API를 실제 보안 설정과 DB로 확인한다. DB는 테스트가 끝나면 되돌아간다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class GameRecordControllerTest {

    private static final Instant T0 = Instant.parse("2026-12-08T01:00:00Z");
    private static final Instant T1 = T0.plusSeconds(3);
    private static final Instant T2 = T0.plusMillis(7_250);

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired UniversityRepository universities;
    @Autowired GameRecorder recorder;
    @Autowired GameSessionService service;

    private University schoolA;
    private University schoolB;
    private Member a;
    private Member b;

    @BeforeEach
    void setUp() throws Exception {
        schoolA = school("기록가대");
        schoolB = school("기록나대");
        a = active("recA", schoolA);
        b = active("recB", schoolB);
    }

    @Test
    void 참가자는_결과와_수를_상태_번호_순서로_본다() throws Exception {
        String id = save(a, b, Games.start(T0), Games.thrown(1, T1), Games.moved(2, T2));

        call(a, "/api/games/" + id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.gameId").value(id))
                .andExpect(jsonPath("$.data.mode").value("FRIENDLY"))
                .andExpect(jsonPath("$.data.endReason").value("COMPLETED"))
                .andExpect(jsonPath("$.data.startedAt").value("2026-12-08T01:00:00Z"))
                .andExpect(jsonPath("$.data.endedAt").value("2026-12-08T01:00:07.250Z"))
                .andExpect(jsonPath("$.data.mySeat").value(0))
                .andExpect(jsonPath("$.data.players[*].seat", contains(0, 1)))
                .andExpect(jsonPath("$.data.players[0].nickname").value(nickname(a)))
                .andExpect(jsonPath("$.data.players[0].university.id").value(schoolA.getId()))
                .andExpect(jsonPath("$.data.players[0].university.shortName").value("기록가대"))
                .andExpect(jsonPath("$.data.players[0].finishedPieces").value(1))
                .andExpect(jsonPath("$.data.players[0].result").value("LOSE"))
                .andExpect(jsonPath("$.data.players[1].result").value("WIN"))
                .andExpect(jsonPath("$.data.moves[*].seq", contains(1, 2)))
                .andExpect(jsonPath("$.data.moves[0].type").value("THROW"))
                .andExpect(jsonPath("$.data.moves[0].throwResult").value("MO"))
                .andExpect(jsonPath("$.data.moves[0].pieceIds", empty()))
                .andExpect(jsonPath("$.data.moves[0].fromNode").value(nullValue()))
                .andExpect(jsonPath("$.data.moves[0].auto").value(false))
                .andExpect(jsonPath("$.data.moves[1].type").value("MOVE"))
                .andExpect(jsonPath("$.data.moves[1].seat").value(1))
                .andExpect(jsonPath("$.data.moves[1].pieceIds", contains(0, 2)))
                .andExpect(jsonPath("$.data.moves[1].fromNode").value(0))
                .andExpect(jsonPath("$.data.moves[1].toNode").value(5))
                .andExpect(jsonPath("$.data.moves[1].finished").value(false))
                .andExpect(jsonPath("$.data.moves[1].capturedPieceIds", contains(1)))
                .andExpect(jsonPath("$.data.moves[1].auto").value(true))
                .andExpect(jsonPath("$.data.moves[1].createdAt").value("2026-12-08T01:00:07.250Z"));
        call(b, "/api/games/" + id).andExpect(jsonPath("$.data.mySeat").value(1));
    }

    @Test
    void 남의_판과_없는_판과_진행_중인_판은_같은_404다() throws Exception {
        String saved = save(a, b, Games.start(T0));
        Member stranger = active("recC", schoolA);
        String running = service.create(List.of(a.id(), b.id()), 0).gameId();

        List<String> bodies = new ArrayList<>();
        bodies.add(notFound(stranger, saved));
        bodies.add(notFound(a, UUID.randomUUID().toString()));
        bodies.add(notFound(a, running));
        bodies.add(notFound(a, "abc"));

        assertThat(bodies).containsOnly(bodies.getFirst());
    }

    @Test
    void 로그인하지_않거나_인증_전_회원은_거절된다() throws Exception {
        String id = save(a, b, Games.start(T0));
        Member pending = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "recP");

        for (String url : List.of("/api/games/" + id, "/api/games/me")) {
            mvc.perform(get(url)).andExpect(status().isUnauthorized());
            call(pending, url).andExpect(status().isForbidden());
        }
    }

    @Test
    void 내_전적은_최근에_끝난_판부터다() throws Exception {
        Member c = active("recD", schoolA);
        String older = save(a, b, Games.start(T0), Games.forfeit(1, T1));
        String newer = save(a, b, Games.start(T0), Games.forfeit(1, T2));
        save(b, c, Games.start(T0), Games.forfeit(1, T2.plusSeconds(60)));

        call(a, "/api/games/me")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.items[*].gameId", contains(newer, older)))
                .andExpect(jsonPath("$.data.items[0].mode").value("FRIENDLY"))
                .andExpect(jsonPath("$.data.items[0].result").value("LOSE"))
                .andExpect(jsonPath("$.data.items[0].endReason").value("COMPLETED"))
                .andExpect(jsonPath("$.data.items[0].finishedPieces").value(1))
                .andExpect(jsonPath("$.data.items[0].opponent.nickname").value(nickname(b)))
                .andExpect(
                        jsonPath("$.data.items[0].opponent.university.id").value(schoolB.getId()))
                .andExpect(jsonPath("$.data.items[0].opponent.finishedPieces").value(4))
                .andExpect(jsonPath("$.data.items[0].endedAt").value("2026-12-08T01:00:07.250Z"));
        call(b, "/api/games/me")
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[1].result").value("WIN"));
        call(c, "/api/games/me").andExpect(jsonPath("$.data.items", hasSize(1)));
    }

    @Test
    void 끝난_시각이_같아도_페이지가_겹치거나_빠지지_않는다() throws Exception {
        List<String> saved = new ArrayList<>();
        for (int i = 0; i < 3; i += 1) {
            saved.add(save(a, b, Games.start(T0), Games.forfeit(1, T1)));
        }

        List<String> seen = new ArrayList<>();
        for (int page = 0; page < 3; page += 1) {
            String body =
                    call(a, "/api/games/me?size=1&page=" + page)
                            .andExpect(jsonPath("$.data.totalPages").value(3))
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            seen.add(JsonPath.read(body, "$.data.items[0].gameId"));
        }

        // 같은 시각이면 나중에 저장한 판이 먼저다.
        assertThat(seen).containsExactlyElementsOf(saved.reversed());
    }

    @Test
    void 닉네임은_지금_것_학교는_저장해_둔_것이다() throws Exception {
        String id = save(a, b, Games.start(T0));
        University moved = school("기록다대");
        em.flush();
        jdbc.update(
                "UPDATE users SET nickname = '새이름', university_id = ? WHERE id = ?",
                moved.getId(),
                b.id());
        em.clear();

        call(a, "/api/games/" + id)
                .andExpect(jsonPath("$.data.players[1].nickname").value("새이름"))
                .andExpect(jsonPath("$.data.players[1].university.id").value(schoolB.getId()));
        call(a, "/api/games/me")
                .andExpect(jsonPath("$.data.items[0].opponent.nickname").value("새이름"))
                .andExpect(
                        jsonPath("$.data.items[0].opponent.university.id").value(schoolB.getId()));
    }

    @Test
    void 학교가_없는_상대는_null이다() throws Exception {
        Member none = active("recE", null);
        String id = save(a, none, Games.start(T0));

        call(a, "/api/games/" + id)
                .andExpect(jsonPath("$.data.players[1].university").value(nullValue()));
        call(a, "/api/games/me")
                .andExpect(jsonPath("$.data.items[0].opponent.university").value(nullValue()));
    }

    @Test
    void 차단한_학교의_심볼은_null이다() throws Exception {
        String id = save(a, b, Games.start(T0));
        em.flush();
        jdbc.update(
                "UPDATE university SET symbol_key = 'symbols/0123456789abcdef.png' WHERE id IN (?, ?)",
                schoolA.getId(),
                schoolB.getId());
        jdbc.update("UPDATE university SET symbol_blocked = TRUE WHERE id = ?", schoolB.getId());
        em.clear();

        call(a, "/api/games/" + id)
                .andExpect(jsonPath("$.data.players[0].university.symbolUrl").isString())
                .andExpect(jsonPath("$.data.players[1].university.symbolUrl").value(nullValue()));
    }

    @Test
    void 잘못된_페이지_값은_400이다() throws Exception {
        for (String query : List.of("page=-1", "page=2147483647", "size=0", "size=51", "page=x")) {
            call(a, "/api/games/me?" + query).andExpect(status().isBadRequest());
        }
        call(a, "/api/games/me?size=50&page=1000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", empty()));
    }

    @Test
    void 점수_변동은_반영한_판에만_있다() throws Exception {
        FinishedGame quick =
                Games.completed(
                        List.of(a.id(), b.id()),
                        GameMode.QUICK,
                        List.of(Games.start(T0), Games.thrown(1, T1)));
        recorder.save(quick);
        em.flush();
        em.clear();
        String friendly = save(a, b, Games.start(T0), Games.thrown(1, T1));

        call(a, "/api/games/" + quick.session().gameId())
                .andExpect(jsonPath("$.data.players[0].mmrDelta").value(-16))
                .andExpect(jsonPath("$.data.players[1].mmrDelta").value(16));
        call(a, "/api/games/" + friendly)
                .andExpect(jsonPath("$.data.players[0].mmrDelta").value(nullValue()))
                .andExpect(jsonPath("$.data.players[1].mmrDelta").value(nullValue()));
        // 두 판의 끝난 시각이 같아 나중에 저장한 친선전이 먼저다.
        call(a, "/api/games/me")
                .andExpect(jsonPath("$.data.items[0].mmrDelta").value(nullValue()))
                .andExpect(jsonPath("$.data.items[1].mmrDelta").value(-16));
        call(b, "/api/games/me").andExpect(jsonPath("$.data.items[1].mmrDelta").value(16));
    }

    @Test
    void 학교_기록_반영_여부는_참가자_각자의_값이다() throws Exception {
        Member none = active("recF", null);
        FinishedGame mixed =
                Games.completed(
                        List.of(none.id(), b.id()),
                        GameMode.QUICK,
                        List.of(Games.start(T0), Games.thrown(1, T1)));
        recorder.save(mixed);
        FinishedGame both =
                Games.completed(
                        List.of(a.id(), b.id()),
                        GameMode.QUICK,
                        List.of(Games.start(T0), Games.thrown(1, T1)));
        recorder.save(both);
        em.flush();
        em.clear();
        String friendly = save(a, b, Games.start(T0), Games.thrown(1, T1));

        // 학교가 없는 회원 쪽만 반영하지 않았다.
        call(b, "/api/games/" + mixed.session().gameId())
                .andExpect(jsonPath("$.data.players[0].schoolCounted").value(false))
                .andExpect(jsonPath("$.data.players[1].schoolCounted").value(true));
        call(b, "/api/games/" + both.session().gameId())
                .andExpect(jsonPath("$.data.players[0].schoolCounted").value(true))
                .andExpect(jsonPath("$.data.players[1].schoolCounted").value(true));
        // 친선전은 둘 다 반영하지 않는다.
        call(a, "/api/games/" + friendly)
                .andExpect(jsonPath("$.data.players[0].schoolCounted").value(false))
                .andExpect(jsonPath("$.data.players[1].schoolCounted").value(false));
        // 내 전적은 조회한 회원의 값이다: 친선전(최근), 둘 다 반영한 빠른 대전.
        call(a, "/api/games/me")
                .andExpect(jsonPath("$.data.items[0].schoolCounted").value(false))
                .andExpect(jsonPath("$.data.items[1].schoolCounted").value(true));
        call(none, "/api/games/me")
                .andExpect(jsonPath("$.data.items[0].schoolCounted").value(false));
        call(b, "/api/games/me")
                .andExpect(
                        jsonPath(
                                        "$.data.items[?(@.gameId == '"
                                                + mixed.session().gameId()
                                                + "')].schoolCounted")
                                .value(true));
    }

    private String save(Member zero, Member one, GameLogEntry... log) {
        FinishedGame finished = Games.completed(List.of(zero.id(), one.id()), List.of(log));
        recorder.save(finished);
        em.flush();
        em.clear();
        return finished.session().gameId();
    }

    private String notFound(Member member, String gameId) throws Exception {
        return call(member, "/api/games/" + gameId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("GAME_NOT_FOUND"))
                .andReturn()
                .getResponse()
                .getContentAsString();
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

    private Member active(String prefix, University school) throws Exception {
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
