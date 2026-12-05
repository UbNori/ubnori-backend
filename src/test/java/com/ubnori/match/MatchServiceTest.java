package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.ActiveGames;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.game.state.TestClock;
import com.ubnori.game.state.TestClockConfig;
import com.ubnori.university.MascotRepository;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** 짝을 지어 판을 만들고 알리는 흐름을 실제 DB·Redis로 확인한다. */
@Import({TestcontainersConfiguration.class, TestClockConfig.class})
@SpringBootTest
class MatchServiceTest {

    @Autowired MatchQueue queue;
    @Autowired MatchProperties properties;
    @Autowired GameSessionService games;
    @Autowired ActiveGames activeGames;
    @Autowired UserRepository users;
    @Autowired MascotRepository mascots;
    @Autowired UniversityRepository universities;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired TestClock clock;

    private final List<Object> published = new CopyOnWriteArrayList<>();
    private final List<String> gameIds = new CopyOnWriteArrayList<>();
    private MatchFixtures fixtures;
    private University schoolA;
    private University schoolB;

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
        clearRedis();
        fixtures = new MatchFixtures(universities, mascots, users, jdbc);
        schoolA = fixtures.school("가대", true);
        schoolB = fixtures.school("나대", false);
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
        clearRedis();
        fixtures.cleanUp();
    }

    private void clearRedis() {
        var keys = redis.keys("match:*");
        var userKeys = redis.keys("user:*:game");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
        if (userKeys != null && !userKeys.isEmpty()) {
            redis.delete(userKeys);
        }
    }

    private MatchService service() {
        return new MatchService(
                queue,
                properties,
                games,
                activeGames,
                users,
                mascots,
                event -> {
                    published.add(event);
                    if (event instanceof MatchFoundEvent found) {
                        gameIds.add(found.match().gameId());
                    }
                },
                clock,
                fixed);
    }

    private Waiter stand(User user) {
        return queue.enqueue(
                new Waiter(
                        user.getId(),
                        user.getUniversity().getId(),
                        user.getMmr(),
                        clock.instant()));
    }

    private List<MatchFoundEvent> found() {
        return published.stream()
                .filter(MatchFoundEvent.class::isInstance)
                .map(MatchFoundEvent.class::cast)
                .toList();
    }

    @Test
    void 다른_학교의_가까운_둘은_판이_만들어지고_줄에서_사라지고_기록된다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1050);
        stand(a);
        stand(b);

        int created = service().matchOnce();

        assertThat(created).isEqualTo(1);
        assertThat(queue.waiters(10)).isEmpty();
        assertThat(found()).hasSize(2);
        String gameId = found().get(0).match().gameId();
        assertThat(activeGames.find(a.getId())).contains(gameId);
        assertThat(activeGames.find(b.getId())).contains(gameId);
        GameSession session = games.get(gameId, a.getId());
        assertThat(session.playerIds()).containsExactlyInAnyOrder(a.getId(), b.getId());
    }

    @Test
    void 알림은_자리와_선공과_상대_정보가_서로_맞는다() {
        User a = fixtures.member("a", schoolA, 1000); // 마스코트 있는 학교
        User b = fixtures.member("b", schoolB, 1000); // 마스코트 없는 학교
        stand(a);
        stand(b);

        service().matchOnce();

        MatchFoundEvent forA =
                found().stream().filter(e -> e.userId() == a.getId()).findFirst().orElseThrow();
        MatchFoundEvent forB =
                found().stream().filter(e -> e.userId() == b.getId()).findFirst().orElseThrow();
        assertThat(forA.match().gameId()).isEqualTo(forB.match().gameId());
        assertThat(forA.match().mySeat()).isNotEqualTo(forB.match().mySeat());
        assertThat(forA.firstSeat()).isEqualTo(forB.firstSeat()).isEqualTo(1);
        GameSession session = games.get(forA.match().gameId(), a.getId());
        assertThat(session.game().currentSeat()).isEqualTo(1);
        assertThat(session.playerIds().get(forA.match().mySeat())).isEqualTo(a.getId());

        assertThat(forA.match().opponent().nickname()).isEqualTo(b.getNickname());
        assertThat(forA.match().opponent().university().id()).isEqualTo(schoolB.getId());
        assertThat(forA.match().opponent().mascot()).isNull(); // 마스코트 없는 학교
        assertThat(forB.match().opponent().nickname()).isEqualTo(a.getNickname());
        assertThat(forB.match().opponent().mascot()).isNotNull();
        assertThat(forB.match().opponent().mascot().name()).isEqualTo("가대 마스코트");
    }

    @Test
    void 같은_학교는_짝이_안_되고_줄에_그대로_있다() {
        stand(fixtures.member("a", schoolA, 1000));
        stand(fixtures.member("b", schoolA, 1000));

        assertThat(service().matchOnce()).isZero();
        assertThat(queue.waiters(10)).hasSize(2);
        assertThat(found()).isEmpty();
    }

    @Test
    void MMR이_벌어진_둘은_기다리면_범위가_넓어져_짝이_된다() {
        stand(fixtures.member("a", schoolA, 1000));
        stand(fixtures.member("b", schoolB, 1300));
        MatchService service = service();

        assertThat(service.matchOnce()).isZero();
        clock.advance(Duration.ofSeconds(20)); // 범위 200
        assertThat(service.matchOnce()).isZero();
        clock.advance(Duration.ofSeconds(20)); // 범위 300(경계 포함)
        assertThat(service.matchOnce()).isEqualTo(1);
    }

    @Test
    void 세_명이면_한_쌍이_되고_한_명은_줄에_남는다() {
        stand(fixtures.member("a", schoolA, 1000));
        stand(fixtures.member("b", schoolB, 1010));
        User c = fixtures.member("c", fixtures.school("다대", false), 1500);
        stand(c);

        assertThat(service().matchOnce()).isEqualTo(1);
        assertThat(queue.waiters(10)).extracting(Waiter::userId).containsExactly(c.getId());
    }

    @Test
    void 동시에_여러_번_훑어도_판은_하나이고_알림은_둘뿐이다() throws Exception {
        stand(fixtures.member("a", schoolA, 1000));
        stand(fixtures.member("b", schoolB, 1000));
        MatchService service = service();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(
                    pool.submit(
                            () -> {
                                go.await();
                                return service.matchOnce();
                            }));
        }
        go.countDown();
        int total = 0;
        for (Future<Integer> f : results) {
            total += f.get(20, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertThat(total).isEqualTo(1);
        assertThat(found()).hasSize(2);
        assertThat(found().stream().map(e -> e.match().gameId()).distinct()).hasSize(1);
    }

    @Test
    void 판_생성이_실패하면_두_사람이_원래_since로_줄에_돌아오고_예외는_밖으로_나오지_않는다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        Waiter wa = stand(a);
        Waiter wb = stand(b);
        GameSessionService broken = mock(GameSessionService.class);
        when(broken.create(anyList(), anyInt())).thenThrow(new IllegalStateException("boom"));
        MatchService service =
                new MatchService(
                        queue,
                        properties,
                        broken,
                        activeGames,
                        users,
                        mascots,
                        published::add,
                        clock,
                        fixed);
        clock.advance(Duration.ofSeconds(3));

        assertThat(service.matchOnce()).isZero();

        assertThat(queue.find(a.getId())).contains(wa);
        assertThat(queue.find(b.getId())).contains(wb);
        assertThat(published).isEmpty();
    }

    @Test
    void 알림을_받는_쪽이_예외를_던져도_판은_만들어져_있다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        stand(a);
        stand(b);
        MatchService service =
                new MatchService(
                        queue,
                        properties,
                        games,
                        activeGames,
                        users,
                        mascots,
                        event -> {
                            if (event instanceof MatchFoundEvent found) {
                                gameIds.add(found.match().gameId());
                            }
                            throw new IllegalStateException("방송 실패");
                        },
                        clock,
                        fixed);

        assertThat(service.matchOnce()).isEqualTo(1);

        assertThat(activeGames.find(a.getId())).isPresent();
        assertThat(activeGames.find(b.getId())).isPresent();
    }
}
