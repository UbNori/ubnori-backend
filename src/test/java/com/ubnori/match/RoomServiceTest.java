package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.ActiveGames;
import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.game.state.TestClock;
import com.ubnori.game.state.TestClockConfig;
import com.ubnori.global.exception.BusinessException;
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
import java.util.concurrent.atomic.AtomicInteger;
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

/** 친선전 방 만들기·입장·취소·조회를 실제 DB·Redis로 확인한다. */
@Import({TestcontainersConfiguration.class, TestClockConfig.class})
@SpringBootTest
class RoomServiceTest {

    @Autowired RoomStore rooms;
    @Autowired RoomProperties properties;
    @Autowired MatchQueue queue;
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

    /** 자리 순서를 뒤집지 않고 선공은 1번 자리(판을 시작하는 쪽 난수). */
    private final RandomGenerator fixed = constant(1, false);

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

    private static RandomGenerator constant(int nextInt, boolean nextBoolean) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public boolean nextBoolean() {
                return nextBoolean;
            }

            @Override
            public int nextInt(int bound) {
                return nextInt;
            }
        };
    }

    /** 코드 글자 여섯 개마다 한 칸씩 올라가는 난수: 첫 코드 AAAAAA, 다음 BBBBBB, … */
    private static RandomGenerator blocksOfSix() {
        AtomicInteger draws = new AtomicInteger();
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public int nextInt(int bound) {
                return (draws.getAndIncrement() / 6) % bound;
            }
        };
    }

    private RoomService service() {
        return service(blocksOfSix(), games, published::add);
    }

    private RoomService service(
            RandomGenerator codeRandom,
            GameSessionService gameService,
            ApplicationEventPublisher publisher) {
        GameStarter starter = new GameStarter(gameService, users, mascots, publisher, fixed);
        return new RoomService(
                rooms, properties, queue, games, activeGames, users, starter, clock, codeRandom);
    }

    private List<MatchFoundEvent> found() {
        return published.stream()
                .filter(MatchFoundEvent.class::isInstance)
                .map(MatchFoundEvent.class::cast)
                .toList();
    }

    private void expectError(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
            com.ubnori.global.exception.ErrorCode code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private void stand(User user) {
        queue.enqueue(
                        new Waiter(
                                user.getId(),
                                user.getUniversity().getId(),
                                user.getMmr(),
                                clock.instant()))
                .orElseThrow();
    }

    // ---- 만들기 ----

    @Test
    void 방을_만들면_코드와_남은_시간이_돌아온다() {
        User a = fixtures.member("a", schoolA, 1000);

        RoomStatus status = service().create(a.getId());

        assertThat(status.status()).isEqualTo(RoomStatus.State.OPEN);
        assertThat(status.code()).hasSize(properties.codeLength());
        assertThat(status.expiresInSeconds())
                .isLessThanOrEqualTo(properties.ttl().toSeconds())
                .isGreaterThanOrEqualTo(properties.ttl().toSeconds() - 1);
        assertThat(status.match()).isNull();
        assertThat(rooms.find(status.code()).orElseThrow().hostId()).isEqualTo(a.getId());
    }

    @Test
    void 판에_있으면_방을_만들_수_없다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        gameIds.add(games.create(List.of(a.getId(), b.getId()), 0).gameId());

        expectError(() -> service().create(a.getId()), RoomErrorCode.ROOM_ALREADY_IN_GAME);

        assertThat(rooms.findByHost(a.getId())).isEmpty();
    }

    @Test
    void 줄에_있으면_방을_만들_수_없다() {
        User a = fixtures.member("a", schoolA, 1000);
        stand(a);

        expectError(() -> service().create(a.getId()), RoomErrorCode.ROOM_IN_QUEUE);

        assertThat(rooms.findByHost(a.getId())).isEmpty();
    }

    @Test
    void 짝_확정_중이면_방을_만들_수_없다() {
        User a = fixtures.member("a", schoolA, 1000);
        redis.opsForValue().set(MatchQueue.pendingKey(a.getId()), "1");

        expectError(() -> service().create(a.getId()), RoomErrorCode.ROOM_IN_QUEUE);
    }

    @Test
    void 이미_방이_있으면_새_코드로_바꾼다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String first = service.create(a.getId()).code();

        String second = service.create(a.getId()).code();

        assertThat(second).isNotEqualTo(first);
        expectError(() -> service.join(b.getId(), first), RoomErrorCode.ROOM_NOT_FOUND);
        RoomStatus joined = service.join(b.getId(), second);
        gameIds.add(joined.match().gameId());
        assertThat(joined.status()).isEqualTo(RoomStatus.State.MATCHED);
    }

    @Test
    void 코드가_겹치면_다시_뽑는다() {
        User a = fixtures.member("a", schoolA, 1000);
        rooms.create(999_001L, "AAAAAA", clock.instant());

        RoomStatus status = service().create(a.getId());

        assertThat(status.code()).isEqualTo("BBBBBB");
    }

    @Test
    void 계속_겹치면_IllegalStateException이다() {
        User a = fixtures.member("a", schoolA, 1000);
        rooms.create(999_001L, "AAAAAA", clock.instant());

        assertThatThrownBy(
                        () -> service(constant(0, false), games, published::add).create(a.getId()))
                .isInstanceOf(IllegalStateException.class);
    }

    // ---- 입장 ----

    @Test
    void 입장하면_판이_친선전으로_만들어지고_둘에게_알려진다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();

        RoomStatus joined = service.join(b.getId(), code);

        assertThat(joined.status()).isEqualTo(RoomStatus.State.MATCHED);
        String gameId = joined.match().gameId();
        gameIds.add(gameId);
        GameSession session = games.get(gameId, a.getId());
        assertThat(session.mode()).isEqualTo(GameMode.FRIENDLY);
        assertThat(session.playerIds()).containsExactlyInAnyOrder(a.getId(), b.getId());
        assertThat(activeGames.find(a.getId())).contains(gameId);
        assertThat(activeGames.find(b.getId())).contains(gameId);
        assertThat(rooms.find(code)).isEmpty();
        assertThat(rooms.findByHost(a.getId())).isEmpty();
        assertThat(queue.isPending(a.getId())).isFalse();
        assertThat(queue.isPending(b.getId())).isFalse();
        assertThat(found()).hasSize(2);
        MatchFoundEvent forA =
                found().stream().filter(e -> e.userId() == a.getId()).findFirst().orElseThrow();
        MatchFoundEvent forB =
                found().stream().filter(e -> e.userId() == b.getId()).findFirst().orElseThrow();
        assertThat(forA.mode()).isEqualTo(GameMode.FRIENDLY);
        assertThat(forB.mode()).isEqualTo(GameMode.FRIENDLY);
        assertThat(forA.match().gameId()).isEqualTo(gameId);
        assertThat(forA.match().mySeat()).isNotEqualTo(forB.match().mySeat());
        assertThat(forA.match().opponent().nickname()).isEqualTo(b.getNickname());
        assertThat(forB.match().opponent().nickname()).isEqualTo(a.getNickname());
        assertThat(joined.match().mySeat()).isEqualTo(forB.match().mySeat());
        assertThat(joined.match().opponent().nickname()).isEqualTo(a.getNickname());
    }

    @Test
    void 같은_학교끼리도_입장된다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolA, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();

        RoomStatus joined = service.join(b.getId(), code);

        gameIds.add(joined.match().gameId());
        assertThat(joined.status()).isEqualTo(RoomStatus.State.MATCHED);
    }

    @Test
    void 소문자와_공백이_섞인_코드로도_입장된다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();

        RoomStatus joined = service.join(b.getId(), "  " + code.toLowerCase() + " ");

        gameIds.add(joined.match().gameId());
        assertThat(joined.status()).isEqualTo(RoomStatus.State.MATCHED);
    }

    @Test
    void 없는_코드와_이상한_코드는_ROOM_NOT_FOUND이고_방은_남는다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();

        for (String raw : new String[] {"ZZZZZZ", "", "   ", "!!", "한글한글한글", "A".repeat(10_000)}) {
            expectError(() -> service.join(b.getId(), raw), RoomErrorCode.ROOM_NOT_FOUND);
        }
        expectError(() -> service.join(b.getId(), null), RoomErrorCode.ROOM_NOT_FOUND);

        assertThat(rooms.find(code)).isPresent();
        assertThat(queue.isPending(b.getId())).isFalse();
    }

    @Test
    void 자기_방에는_입장할_수_없고_방은_남는다() {
        User a = fixtures.member("a", schoolA, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();

        expectError(() -> service.join(a.getId(), code), RoomErrorCode.ROOM_OWN_ROOM);

        assertThat(rooms.find(code)).isPresent();
        assertThat(queue.isPending(a.getId())).isFalse();
    }

    @Test
    void 판에_있는_손님은_입장할_수_없고_방은_남는다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        User c = fixtures.member("c", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        gameIds.add(games.create(List.of(b.getId(), c.getId()), 0).gameId());

        expectError(() -> service.join(b.getId(), code), RoomErrorCode.ROOM_ALREADY_IN_GAME);

        assertThat(rooms.find(code)).isPresent();
    }

    @Test
    void 줄에_있는_손님은_입장할_수_없고_방은_남는다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        stand(b);

        expectError(() -> service.join(b.getId(), code), RoomErrorCode.ROOM_IN_QUEUE);

        assertThat(rooms.find(code)).isPresent();
    }

    @Test
    void 자기_방이_있는_손님은_입장할_수_없고_두_방_모두_남는다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        String own = service.create(b.getId()).code();

        expectError(() -> service.join(b.getId(), code), RoomErrorCode.ROOM_HAS_ROOM);

        assertThat(rooms.find(code)).isPresent();
        assertThat(rooms.find(own)).isPresent();
    }

    @Test
    void 방장이_정지된_방은_404이고_방이_지워진다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        jdbc.update("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", a.getId());

        expectError(() -> service.join(b.getId(), code), RoomErrorCode.ROOM_NOT_FOUND);

        assertThat(rooms.find(code)).isEmpty();
        assertThat(rooms.findByHost(a.getId())).isEmpty();
        assertThat(activeGames.find(b.getId())).isEmpty();
        assertThat(found()).isEmpty();
    }

    @Test
    void 방장_회원이_사라진_방도_404이고_방이_지워진다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        jdbc.update("DELETE FROM users WHERE id = ?", a.getId());

        expectError(() -> service.join(b.getId(), code), RoomErrorCode.ROOM_NOT_FOUND);

        assertThat(rooms.find(code)).isEmpty();
        assertThat(rooms.findByHost(a.getId())).isEmpty();
        assertThat(activeGames.find(b.getId())).isEmpty();
    }

    @Test
    void 판_생성이_실패하면_방이_남은_시간_그대로_되살아난다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService healthy = service();
        String code = healthy.create(a.getId()).code();
        Duration before = rooms.find(code).orElseThrow().remaining();
        GameSessionService broken = spy(games);
        doThrow(new IllegalStateException("저장 실패"))
                .when(broken)
                .create(anyList(), anyInt(), any(GameMode.class));
        RoomService failing = service(blocksOfSix(), broken, published::add);

        assertThatThrownBy(() -> failing.join(b.getId(), code))
                .isInstanceOf(IllegalStateException.class);

        RoomStore.Room restored = rooms.find(code).orElseThrow();
        assertThat(restored.hostId()).isEqualTo(a.getId());
        assertThat(restored.remaining()).isLessThanOrEqualTo(before);
        assertThat(rooms.findByHost(a.getId())).isPresent();
        assertThat(queue.isPending(a.getId())).isFalse();
        assertThat(queue.isPending(b.getId())).isFalse();
        assertThat(activeGames.find(a.getId())).isEmpty();
        assertThat(activeGames.find(b.getId())).isEmpty();
        assertThat(found()).isEmpty();
        // 되살아난 방으로 다시 들어오면 된다.
        RoomStatus retry = healthy.join(b.getId(), code);
        gameIds.add(retry.match().gameId());
        assertThat(retry.status()).isEqualTo(RoomStatus.State.MATCHED);
    }

    @Test
    void 방을_되살리는_동안에는_두_사람의_표식이_남아_있다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        String code = service().create(a.getId()).code();
        GameSessionService broken = spy(games);
        doThrow(new IllegalStateException("저장 실패"))
                .when(broken)
                .create(anyList(), anyInt(), any(GameMode.class));
        RoomStore watched = spy(rooms);
        List<Boolean> pendingWhileRestoring = new CopyOnWriteArrayList<>();
        doAnswer(
                        invocation -> {
                            pendingWhileRestoring.add(queue.isPending(a.getId()));
                            pendingWhileRestoring.add(queue.isPending(b.getId()));
                            return invocation.callRealMethod();
                        })
                .when(watched)
                .restore(any(RoomStore.Room.class));
        GameStarter starter = new GameStarter(broken, users, mascots, published::add, fixed);
        RoomService failing =
                new RoomService(
                        watched,
                        properties,
                        queue,
                        games,
                        activeGames,
                        users,
                        starter,
                        clock,
                        blocksOfSix());

        assertThatThrownBy(() -> failing.join(b.getId(), code))
                .isInstanceOf(IllegalStateException.class);

        // 표식이 먼저 사라지면 그 틈에 방장이 줄에 서거나 방을 취소해도 되살아난 방과 어긋난다.
        assertThat(pendingWhileRestoring).containsExactly(true, true);
        assertThat(queue.isPending(a.getId())).isFalse();
        assertThat(queue.isPending(b.getId())).isFalse();
        assertThat(rooms.find(code)).isPresent();
    }

    @Test
    void 알림을_못_보내도_입장은_성공한다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service =
                service(
                        blocksOfSix(),
                        games,
                        event -> {
                            throw new IllegalStateException("보낼 수 없다");
                        });
        String code = service.create(a.getId()).code();

        RoomStatus joined = service.join(b.getId(), code);

        gameIds.add(joined.match().gameId());
        assertThat(joined.status()).isEqualTo(RoomStatus.State.MATCHED);
        assertThat(games.get(joined.match().gameId(), a.getId()).mode())
                .isEqualTo(GameMode.FRIENDLY);
    }

    @Test
    void 방장이_접속하지_않아도_입장하면_판과_이탈_마감이_만들어진다() {
        // 방장의 연결은 방과 무관하다. 방장이 자리를 비웠다면 #27의 이탈 유예가 정리한다.
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();

        RoomStatus joined = service.join(b.getId(), code);

        String gameId = joined.match().gameId();
        gameIds.add(gameId);
        assertThat(redis.opsForZSet().score("game:deadlines", "ABSENT:" + gameId + ":0"))
                .isNotNull();
        assertThat(redis.opsForZSet().score("game:deadlines", "ABSENT:" + gameId + ":1"))
                .isNotNull();
    }

    @Test
    void 두_손님이_동시에_입장하면_한_명만_된다() throws Exception {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        User c = fixtures.member("c", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<RoomStatus>> results = new ArrayList<>();
        for (User guest : List.of(b, c)) {
            results.add(
                    pool.submit(
                            () -> {
                                go.await();
                                return service.join(guest.getId(), code);
                            }));
        }
        go.countDown();

        int joined = 0;
        int rejected = 0;
        for (Future<RoomStatus> result : results) {
            try {
                RoomStatus status = result.get(10, TimeUnit.SECONDS);
                gameIds.add(status.match().gameId());
                joined++;
            } catch (java.util.concurrent.ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(BusinessException.class);
                assertThat(((BusinessException) e.getCause()).getErrorCode())
                        .isEqualTo(RoomErrorCode.ROOM_NOT_FOUND);
                rejected++;
            }
        }
        pool.shutdownNow();

        assertThat(joined).isEqualTo(1);
        assertThat(rejected).isEqualTo(1);
        assertThat(found()).hasSize(2);
    }

    // ---- 취소와 조회 ----

    @Test
    void 방장이_취소하면_NONE이고_이후_입장은_404다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();

        RoomStatus cancelled = service.cancel(a.getId());

        assertThat(cancelled.status()).isEqualTo(RoomStatus.State.NONE);
        expectError(() -> service.join(b.getId(), code), RoomErrorCode.ROOM_NOT_FOUND);
    }

    @Test
    void 방이_없어도_취소는_NONE이다() {
        User a = fixtures.member("a", schoolA, 1000);

        assertThat(service().cancel(a.getId()).status()).isEqualTo(RoomStatus.State.NONE);
    }

    @Test
    void 취소는_판_만드는_중이면_끝나길_기다려_MATCHED를_돌려준다() throws Exception {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        // 입장이 방을 소비하고 표식을 쓴 직후 상태를 흉내 낸다.
        assertThat(rooms.join(code, b.getId()).status()).isEqualTo(RoomStore.JoinStatus.JOINED);
        Thread maker =
                new Thread(
                        () -> {
                            try {
                                Thread.sleep(200);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            gameIds.add(
                                    games.create(
                                                    List.of(a.getId(), b.getId()),
                                                    0,
                                                    GameMode.FRIENDLY)
                                            .gameId());
                            queue.clearPending(a.getId(), b.getId());
                        });
        maker.start();
        long start = System.nanoTime();

        RoomStatus cancelled = service.cancel(a.getId());

        Duration waited = Duration.ofNanos(System.nanoTime() - start);
        maker.join();
        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(150));
        assertThat(cancelled.status()).isEqualTo(RoomStatus.State.MATCHED);
    }

    @Test
    void 상태는_판_표식_방_없음_순서로_본다() {
        User a = fixtures.member("a", schoolA, 1000);
        User b = fixtures.member("b", schoolB, 1000);
        RoomService service = service();
        assertThat(service.status(a.getId()).status()).isEqualTo(RoomStatus.State.NONE);

        String code = service.create(a.getId()).code();
        RoomStatus open = service.status(a.getId());
        assertThat(open.status()).isEqualTo(RoomStatus.State.OPEN);
        assertThat(open.code()).isEqualTo(code);
        assertThat(open.expiresInSeconds()).isPositive();

        // 입장이 방을 소비한 직후: 방은 없고 표식만 있다.
        rooms.join(code, b.getId());
        RoomStatus creating = service.status(a.getId());
        assertThat(creating.status()).isEqualTo(RoomStatus.State.OPEN);
        assertThat(creating.code()).isNull();
        assertThat(creating.expiresInSeconds()).isZero();

        gameIds.add(games.create(List.of(a.getId(), b.getId()), 0, GameMode.FRIENDLY).gameId());
        queue.clearPending(a.getId(), b.getId());
        RoomStatus matched = service.status(a.getId());
        assertThat(matched.status()).isEqualTo(RoomStatus.State.MATCHED);
        assertThat(matched.match().opponent().nickname()).isEqualTo(b.getNickname());
        assertThat(service.status(b.getId()).match().opponent().nickname())
                .isEqualTo(a.getNickname());
    }

    @Test
    void 방_키가_없고_방장_키만_남으면_상태는_NONE이고_키가_정리된다() {
        User a = fixtures.member("a", schoolA, 1000);
        RoomService service = service();
        String code = service.create(a.getId()).code();
        redis.delete(RoomStore.roomKey(code));

        assertThat(service.status(a.getId()).status()).isEqualTo(RoomStatus.State.NONE);

        assertThat(redis.hasKey(RoomStore.hostKey(a.getId()))).isFalse();
    }
}
