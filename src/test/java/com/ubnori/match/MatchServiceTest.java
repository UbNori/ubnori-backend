package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.ActiveGames;
import com.ubnori.game.state.GameMode;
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
    @Autowired RoomStore rooms;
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
        for (String pattern : List.of("match:*", "user:*:game", "room:*", "user:*:room")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private MatchService service() {
        return service(fixed);
    }

    private MatchService service(RandomGenerator random) {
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
                random);
    }

    private Waiter stand(User user) {
        return queue.enqueue(
                        new Waiter(
                                user.getId(),
                                user.getUniversity().getId(),
                                user.getMmr(),
                                clock.instant()))
                .orElseThrow();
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
    void 줄에_남은_정지_회원은_짝짓지_않고_상대만_원래_자리로_되돌린다() {
        User suspended = fixtures.member("s", schoolA, 1000);
        User other = fixtures.member("o", schoolB, 1000);
        stand(suspended);
        Waiter waiting = stand(other);
        // 정지가 커밋되는 순간과 겹쳐, 리스너가 정리한 뒤에 줄에 들어온 경우
        jdbc.update(
                "UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", suspended.getId());

        int created = service().matchOnce();

        assertThat(created).isZero();
        assertThat(found()).isEmpty();
        assertThat(activeGames.find(other.getId())).isEmpty();
        assertThat(queue.find(suspended.getId())).isEmpty();
        assertThat(queue.waiters(10)).containsExactly(waiting);
    }

    @Test
    void 빠른_대전으로_만든_판은_QUICK이다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        stand(a);
        stand(b);

        service().matchOnce();

        assertThat(found())
                .hasSize(2)
                .allSatisfy(e -> assertThat(e.mode()).isEqualTo(GameMode.QUICK));
        GameSession session = games.get(found().get(0).match().gameId(), a.getId());
        assertThat(session.mode()).isEqualTo(GameMode.QUICK);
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
    void 난수가_뒤집으라고_하면_자리가_바뀌고_선공도_난수를_따른다() {
        RandomGenerator flip =
                new RandomGenerator() {
                    @Override
                    public long nextLong() {
                        return 0;
                    }

                    @Override
                    public boolean nextBoolean() {
                        return true;
                    }

                    @Override
                    public int nextInt(int bound) {
                        return 0;
                    }
                };
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        stand(a);
        stand(b);

        service(flip).matchOnce();

        MatchFoundEvent forA =
                found().stream().filter(e -> e.userId() == a.getId()).findFirst().orElseThrow();
        MatchFoundEvent forB =
                found().stream().filter(e -> e.userId() == b.getId()).findFirst().orElseThrow();
        // 줄에서 먼저 처리되는 쪽이 a이고, 뒤집으면 a가 1번 자리, b가 0번 자리다.
        assertThat(forA.match().mySeat()).isEqualTo(1);
        assertThat(forB.match().mySeat()).isZero();
        assertThat(forA.firstSeat()).isZero();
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
        when(broken.create(anyList(), anyInt(), any(GameMode.class)))
                .thenThrow(new IllegalStateException("boom"));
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

    // ---- 서기·취소·상태 ----

    @Test
    void 줄에_서면_기다리는_중이고_두_번_눌러도_처음_선_시각이_이어진다() {
        User a = fixtures.member("a", schoolA, 1000);
        MatchService service = service();

        MatchStatus first = service.enqueue(a.getId());
        clock.advance(Duration.ofSeconds(5));
        MatchStatus second = service.enqueue(a.getId());

        assertThat(first.status()).isEqualTo(MatchStatus.State.WAITING);
        assertThat(second.status()).isEqualTo(MatchStatus.State.WAITING);
        assertThat(second.waitedSeconds()).isEqualTo(5);
        assertThat(queue.waiters(10)).hasSize(1);
    }

    @Test
    void 두_번째로_선_사람이_짝이_맞으면_바로_MATCHED를_받는다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        MatchService service = service();

        service.enqueue(a.getId());
        MatchStatus second = service.enqueue(b.getId());

        assertThat(second.status()).isEqualTo(MatchStatus.State.MATCHED);
        assertThat(second.match().opponent().nickname()).isEqualTo(a.getNickname());
        assertThat(service.status(a.getId()).status()).isEqualTo(MatchStatus.State.MATCHED);
        assertThat(service.status(a.getId()).match().gameId()).isEqualTo(second.match().gameId());
    }

    @Test
    void 판에_있는_회원은_줄에_설_수_없다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        MatchService service = service();
        service.enqueue(a.getId());
        service.enqueue(b.getId());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.enqueue(a.getId()))
                .isInstanceOfSatisfying(
                        com.ubnori.global.exception.BusinessException.class,
                        e ->
                                assertThat(e.getErrorCode())
                                        .isEqualTo(MatchErrorCode.MATCH_ALREADY_IN_GAME));
        assertThat(queue.find(a.getId())).isEmpty();
    }

    @Test
    void 판_상태가_사라진_회원은_다시_설_수_있다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        MatchService service = service();
        service.enqueue(a.getId());
        String gameId = service.enqueue(b.getId()).match().gameId();
        redis.delete("game:{" + gameId + "}:state");

        assertThat(service.status(a.getId()).status()).isEqualTo(MatchStatus.State.NONE);
        assertThat(service.enqueue(a.getId()).status()).isEqualTo(MatchStatus.State.WAITING);
    }

    @Test
    void 줄에_선_직후_짝을_찾다_실패해도_서기는_성공한다() {
        User a = fixtures.member("a", schoolA, 1000);
        MatchQueue failing = org.mockito.Mockito.spy(queue);
        org.mockito.Mockito.doThrow(new IllegalStateException("redis down"))
                .when(failing)
                .waiters(anyInt());
        MatchService service =
                new MatchService(
                        failing,
                        properties,
                        games,
                        activeGames,
                        users,
                        mascots,
                        published::add,
                        clock,
                        fixed);

        assertThat(service.enqueue(a.getId()).status()).isEqualTo(MatchStatus.State.WAITING);
    }

    @Test
    void 취소하면_NONE이고_줄에_없어도_오류가_아니다() {
        User a = fixtures.member("a", schoolA, 1000);
        MatchService service = service();
        service.enqueue(a.getId());

        assertThat(service.cancel(a.getId()).status()).isEqualTo(MatchStatus.State.NONE);
        assertThat(service.cancel(a.getId()).status()).isEqualTo(MatchStatus.State.NONE);
        assertThat(queue.find(a.getId())).isEmpty();
    }

    @Test
    void 짝이_지어진_뒤의_취소는_MATCHED를_돌려준다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        MatchService service = service();
        service.enqueue(a.getId());
        service.enqueue(b.getId());

        assertThat(service.cancel(a.getId()).status()).isEqualTo(MatchStatus.State.MATCHED);
    }

    @Test
    void 줄에_없는_회원의_상태는_NONE() {
        User a = fixtures.member("a", schoolA, 1000);

        assertThat(service().status(a.getId())).isEqualTo(MatchStatus.none());
    }

    @Test
    void 연결이_끊기면_줄에서_빠지고_유효_시간_갱신은_빠진_항목을_되살리지_않는다() {
        User a = fixtures.member("a", schoolA, 1000);
        MatchService service = service();
        service.enqueue(a.getId());

        service.disconnected(a.getId());
        service.keepAlive(a.getId());

        assertThat(queue.find(a.getId())).isEmpty();
        assertThat(service.status(a.getId()).status()).isEqualTo(MatchStatus.State.NONE);
    }

    // ---- 리뷰에서 찾은 경쟁 ----

    @Test
    void 늦게_도착한_서기_요청은_그사이_판이_된_사람을_줄에_되살리지_못한다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        MatchService matcher = service();
        stand(a);
        stand(b);
        MatchQueue lateQueue = org.mockito.Mockito.spy(queue);
        org.mockito.Mockito.doAnswer(
                        invocation -> {
                            matcher.matchOnce(); // 서기 요청이 처리되는 사이 검사기가 먼저 짝을 짓는다.
                            return invocation.callRealMethod();
                        })
                .when(lateQueue)
                .enqueue(org.mockito.ArgumentMatchers.argThat(w -> w.userId() == a.getId()));
        MatchService late =
                new MatchService(
                        lateQueue,
                        properties,
                        games,
                        activeGames,
                        users,
                        mascots,
                        published::add,
                        clock,
                        fixed);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> late.enqueue(a.getId()))
                .isInstanceOf(com.ubnori.global.exception.BusinessException.class);

        assertThat(queue.find(a.getId())).isEmpty();
        assertThat(found()).hasSize(2);
    }

    @Test
    void 짝을_가져간_뒤_판이_만들어지기_전에_선_항목은_판이_만들어진_뒤_정리된다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        stand(a);
        stand(b);
        GameSessionService slow = org.mockito.Mockito.spy(games);
        org.mockito.Mockito.doAnswer(
                        invocation -> {
                            // 판을 만드는 사이 이 회원의 서기 요청이 들어온다(검사는 이미 지나갔다고 하자).
                            queue.clearPending(a.getId());
                            stand(a);
                            return invocation.callRealMethod();
                        })
                .when(slow)
                .create(anyList(), anyInt(), any(GameMode.class));
        MatchService service =
                new MatchService(
                        queue,
                        properties,
                        slow,
                        activeGames,
                        users,
                        mascots,
                        published::add,
                        clock,
                        fixed);

        service.matchOnce();

        assertThat(queue.find(a.getId())).isEmpty();
        assertThat(queue.find(b.getId())).isEmpty();
        assertThat(activeGames.find(a.getId())).isPresent();
    }

    @Test
    void 짝을_확정하는_중에_온_취소는_판이_정해질_때까지_기다려_MATCHED를_돌려준다() throws Exception {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        stand(a);
        stand(b);
        MatchService matcher = service();
        GameSessionService slow = org.mockito.Mockito.spy(games);
        CountDownLatch inCreate = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(
                        invocation -> {
                            inCreate.countDown();
                            Thread.sleep(300);
                            return invocation.callRealMethod();
                        })
                .when(slow)
                .create(anyList(), anyInt(), any(GameMode.class));
        MatchService slowService =
                new MatchService(
                        queue,
                        properties,
                        slow,
                        activeGames,
                        users,
                        mascots,
                        published::add,
                        clock,
                        fixed);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<Integer> matching = pool.submit(slowService::matchOnce);
        assertThat(inCreate.await(5, TimeUnit.SECONDS)).isTrue();

        MatchStatus cancelled = matcher.cancel(a.getId());

        assertThat(matching.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        pool.shutdownNow();
        assertThat(cancelled.status()).isEqualTo(MatchStatus.State.MATCHED);
    }

    @Test
    void 짝을_확정하는_중에_온_상태_조회는_NONE이_아니라_기다리는_중이다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        stand(a);
        stand(b);
        queue.claim(a.getId(), b.getId());

        assertThat(service().status(a.getId()).status()).isEqualTo(MatchStatus.State.WAITING);
        queue.clearPending(a.getId(), b.getId());
        assertThat(service().status(a.getId()).status()).isEqualTo(MatchStatus.State.NONE);
    }

    @Test
    void 방이_있는_회원이_줄에_서면_MATCH_HAS_ROOM이다() {
        User a = fixtures.member("a", schoolA, 1000);
        rooms.create(a.getId(), "K7M2XQ", clock.instant());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service().enqueue(a.getId()))
                .isInstanceOfSatisfying(
                        com.ubnori.global.exception.BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(MatchErrorCode.MATCH_HAS_ROOM));
        assertThat(queue.find(a.getId())).isEmpty();
        assertThat(rooms.find("K7M2XQ")).isPresent();
    }

    @Test
    void 방_키가_사라져_방장_키만_남았으면_줄_서기를_막지_않는다() {
        User a = fixtures.member("a", schoolA, 1000);
        rooms.create(a.getId(), "K7M2XQ", clock.instant());
        redis.delete(RoomStore.roomKey("K7M2XQ"));

        MatchStatus status = service().enqueue(a.getId());

        assertThat(status.status()).isEqualTo(MatchStatus.State.WAITING);
    }

    @Test
    void 방이_없으면_줄_서기는_그대로다() {
        User a = fixtures.member("a", schoolA, 1000);

        assertThat(service().enqueue(a.getId()).status()).isEqualTo(MatchStatus.State.WAITING);
    }
}
