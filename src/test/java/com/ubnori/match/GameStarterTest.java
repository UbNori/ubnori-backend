package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.ActiveGames;
import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.university.MascotRepository;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** 두 사람의 판을 만들고 알림을 내는 부분을 실제 DB·Redis로 확인한다(빠른 대전과 친선전이 같이 쓴다). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameStarterTest {

    @Autowired GameSessionService games;
    @Autowired ActiveGames activeGames;
    @Autowired UserRepository users;
    @Autowired MascotRepository mascots;
    @Autowired UniversityRepository universities;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private final List<Object> published = new ArrayList<>();
    private final List<String> gameIds = new ArrayList<>();
    private MatchFixtures fixtures;
    private University withMascot;
    private University withoutMascot;

    /** 항상 같은 값: 자리 순서를 뒤집지 않고 선공은 1번 자리. */
    private final RandomGenerator fixed =
            new RandomGenerator() {
                @Override
                public long nextLong() {
                    return 0;
                }

                @Override
                public boolean nextBoolean() {
                    return false;
                }

                @Override
                public int nextInt(int bound) {
                    return 1;
                }
            };

    @BeforeEach
    void setUp() {
        fixtures = new MatchFixtures(universities, mascots, users, jdbc);
        withMascot = fixtures.school("가대", true);
        withoutMascot = fixtures.school("나대", false);
    }

    @AfterEach
    void tearDown() {
        for (String id : gameIds) {
            redis.delete("game:{" + id + "}:state");
            redis.opsForZSet()
                    .remove(
                            "game:deadlines",
                            "TURN:" + id,
                            "ABSENT:" + id + ":0",
                            "ABSENT:" + id + ":1");
        }
        var keys = redis.keys("user:*:game");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
        fixtures.cleanUp();
    }

    private GameStarter starter() {
        return starter(published::add);
    }

    private GameStarter starter(ApplicationEventPublisher publisher) {
        return new GameStarter(games, users, mascots, publisher, fixed);
    }

    @Test
    void 두_사람의_판을_종류와_함께_만들고_알림_둘을_돌려준다() {
        User a = fixtures.member("a", withMascot, 1000);
        User b = fixtures.member("b", withoutMascot, 1000);

        GameStarter.Started started =
                starter().start(List.of(a.getId(), b.getId()), GameMode.FRIENDLY);
        gameIds.add(started.session().gameId());

        GameSession session = started.session();
        assertThat(session.mode()).isEqualTo(GameMode.FRIENDLY);
        assertThat(session.playerIds()).containsExactly(a.getId(), b.getId());
        assertThat(started.events()).hasSize(2);
        MatchFoundEvent forA = started.eventFor(a.getId());
        MatchFoundEvent forB = started.eventFor(b.getId());
        assertThat(forA.match().gameId()).isEqualTo(session.gameId());
        assertThat(forB.match().gameId()).isEqualTo(session.gameId());
        assertThat(forA.match().mySeat()).isZero();
        assertThat(forB.match().mySeat()).isEqualTo(1);
        assertThat(forA.firstSeat()).isEqualTo(1).isEqualTo(forB.firstSeat());
        assertThat(forA.mode()).isEqualTo(GameMode.FRIENDLY).isEqualTo(forB.mode());
        assertThat(forA.match().opponent().nickname()).isEqualTo(b.getNickname());
        assertThat(forB.match().opponent().nickname()).isEqualTo(a.getNickname());
        assertThat(forA.match().opponent().mascot()).isNull(); // 상대(b)의 학교에는 마스코트가 없다
        assertThat(forB.match().opponent().mascot()).isNotNull();
        assertThat(activeGames.find(a.getId())).contains(session.gameId());
        assertThat(activeGames.find(b.getId())).contains(session.gameId());
        assertThat(published).isEmpty(); // 알림은 announce가 낸다
    }

    @Test
    void 상대_학교의_심볼_주소를_담는다() {
        withMascot.changeSymbol("symbols/" + "b".repeat(64) + ".png");
        University saved = universities.save(withMascot);
        User a = fixtures.member("a", saved, 1000);
        User b = fixtures.member("b", withoutMascot, 1000);

        GameStarter.Started started =
                starter().start(List.of(a.getId(), b.getId()), GameMode.QUICK);
        gameIds.add(started.session().gameId());

        assertThat(started.eventFor(b.getId()).match().opponent().university().symbolUrl())
                .isEqualTo(saved.symbolUrl())
                .isEqualTo("/api/universities/" + saved.getId() + "/symbol?v=bbbbbbbbbbbb");
        assertThat(started.eventFor(a.getId()).match().opponent().university().symbolUrl())
                .isNull();
    }

    @Test
    void 회원이_없으면_판을_만들지_않는다() {
        User a = fixtures.member("a", withMascot, 1000);

        assertThatThrownBy(() -> starter().start(List.of(a.getId(), 999_999_999L), GameMode.QUICK))
                .isInstanceOf(IllegalStateException.class);

        assertThat(activeGames.find(a.getId())).isEmpty();
    }

    @Test
    void 알림은_이벤트마다_내고_못_보내도_예외가_나가지_않는다() {
        User a = fixtures.member("a", withMascot, 1000);
        User b = fixtures.member("b", withoutMascot, 1000);
        GameStarter.Started started =
                starter().start(List.of(a.getId(), b.getId()), GameMode.QUICK);
        gameIds.add(started.session().gameId());

        starter().announce(started);
        assertThat(published).containsExactlyElementsOf(started.events());

        GameStarter failing =
                starter(
                        event -> {
                            throw new IllegalStateException("보낼 수 없다");
                        });
        assertThatCode(() -> failing.announce(started)).doesNotThrowAnyException();
    }

    @Test
    void 상태_조회용_모습은_내_자리와_상대를_담는다() {
        User a = fixtures.member("a", withMascot, 1000);
        User b = fixtures.member("b", withoutMascot, 1000);
        GameStarter.Started started =
                starter().start(List.of(a.getId(), b.getId()), GameMode.QUICK);
        gameIds.add(started.session().gameId());

        MatchView view = starter().viewOf(b.getId(), started.session());

        assertThat(view.gameId()).isEqualTo(started.session().gameId());
        assertThat(view.mySeat()).isEqualTo(1);
        assertThat(view.opponent().nickname()).isEqualTo(a.getNickname());
    }
}
