package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.GameRuleException;
import com.ubnori.game.engine.Piece;
import com.ubnori.game.engine.PieceState;
import com.ubnori.game.engine.Side;
import com.ubnori.game.engine.Thrower;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.global.exception.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 진행 중 게임의 저장·동시 요청·만료를 실제 Redis로 확인한다. 게임 번호는 매번 새로 만들어 서로 겹치지 않는다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameSessionServiceTest {

    private static final long ZERO = 10L;
    private static final long ONE = 20L;
    private static final long STRANGER = 30L;

    @Autowired GameSessionService autowired;
    @Autowired GameStateStore store;
    @Autowired GameLock lock;
    @Autowired GameStateCodec codec;
    @Autowired GameStateProperties properties;
    @Autowired GameTurnProperties turnProperties;
    @Autowired GamePresenceProperties presenceProperties;
    @Autowired DeadlineIndex index;
    @Autowired StringRedisTemplate redis;
    @Autowired GameRecordProperties recordProperties;

    @Test
    void 게임을_만들면_두_회원_모두_그_판에_있다고_기록된다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0);

        ActiveGames active = new ActiveGames(redis, store, properties);
        assertThat(active.find(ZERO)).contains(created.gameId());
        assertThat(active.find(ONE)).contains(created.gameId());
    }

    @Test
    void 새_게임은_상태_번호_0으로_저장되고_참가자가_읽는다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 1);

        assertThat(created.seq()).isZero();
        assertThat(created.game()).isEqualTo(Game.start(1));
        assertThat(autowired.get(created.gameId(), ZERO)).isEqualTo(created);
        assertThat(autowired.get(created.gameId(), ONE)).isEqualTo(created);
        assertThat(autowired.create(List.of(ZERO, ONE), 0).gameId()).isNotEqualTo(created.gameId());
    }

    @Test
    void 친선전으로_만든_판은_종류가_남는다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0, GameMode.FRIENDLY);

        assertThat(created.mode()).isEqualTo(GameMode.FRIENDLY);
        assertThat(autowired.get(created.gameId(), ZERO).mode()).isEqualTo(GameMode.FRIENDLY);
    }

    @Test
    void 종류를_안_정하고_만든_판은_빠른_대전이다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0);

        assertThat(created.mode()).isEqualTo(GameMode.QUICK);
        assertThat(autowired.get(created.gameId(), ZERO).mode()).isEqualTo(GameMode.QUICK);
    }

    @Test
    void 같은_사람_둘로는_게임을_만들지_않는다() {
        assertThatThrownBy(() -> autowired.create(List.of(ZERO, ZERO), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 이미_있는_게임_번호는_덮어쓰지_않는다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0);

        assertThat(
                        store.create(
                                new GameSession(
                                        created.gameId(),
                                        List.of(STRANGER, ONE),
                                        9,
                                        Game.start(1))))
                .isFalse();
        assertThat(saved(created.gameId())).isEqualTo(created);
    }

    @Test
    void 행동마다_상태가_저장되고_상태_번호가_1씩_늘며_일어난_일을_돌려준다() {
        GameSessionService service = serviceThrowing(YutResult.GAE);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();

        GameSessionService.Applied thrown = service.throwSticks(id, ZERO, 0);

        assertThat(thrown.session().seq()).isEqualTo(1);
        assertThat(thrown.events()).hasExactlyElementsOfTypes(GameEvent.Thrown.class);
        assertThat(saved(id)).isEqualTo(thrown.session());

        GameSessionService.Applied moved = service.move(id, ZERO, 1, YutResult.GAE, 0);

        assertThat(moved.session().seq()).isEqualTo(2);
        assertThat(moved.events())
                .hasExactlyElementsOfTypes(GameEvent.Moved.class, GameEvent.TurnChanged.class);
        assertThat(moved.session().game().side(0).piece(0).node()).isEqualTo(2);
        assertThat(moved.session().game().currentSeat()).isEqualTo(1);
        assertThat(saved(id)).isEqualTo(moved.session());
        assertThat(redis.hasKey(GameLock.key(id))).isFalse();
    }

    @Test
    void 새_게임은_마감과_두_자리의_이탈_마감을_색인에_올린다() {
        TestClock clock = new TestClock();
        GameSessionService service = newService(store, lock, () -> YutResult.DO, clock);

        GameSession created = service.create(List.of(ZERO, ONE), 0);

        Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        assertThat(created.turnDeadline()).isEqualTo(now.plus(turnProperties.limit()));
        assertThat(created.timeoutStreaks()).containsExactly(0, 0);
        assertThat(created.endReason()).isNull();
        assertThat(saved(created.gameId())).isEqualTo(created);
        String id = created.gameId();
        assertThat(score(DeadlineIndex.turnMember(id)))
                .isEqualTo(
                        (double)
                                created.turnDeadline().plus(turnProperties.slack()).toEpochMilli());
        for (int seat = 0; seat < 2; seat += 1) {
            assertThat(score(DeadlineIndex.absentMember(id, seat)))
                    .isEqualTo((double) now.plus(presenceProperties.grace()).toEpochMilli());
        }
    }

    @Test
    void 던지기와_이동이_반영될_때마다_마감이_지금부터_다시_센다() {
        TestClock clock = new TestClock();
        GameSessionService service = newService(store, lock, () -> YutResult.GAE, clock);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();

        clock.advance(Duration.ofSeconds(5));
        GameSession thrown = service.throwSticks(id, ZERO, 0).session();
        assertThat(thrown.turnDeadline())
                .isEqualTo(
                        clock.instant()
                                .truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
                                .plus(turnProperties.limit()));

        clock.advance(Duration.ofSeconds(7));
        GameSession moved = service.move(id, ZERO, 1, YutResult.GAE, 0).session();
        assertThat(moved.turnDeadline())
                .isEqualTo(
                        clock.instant()
                                .truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
                                .plus(turnProperties.limit()));
        assertThat(score(DeadlineIndex.turnMember(id)))
                .isEqualTo(
                        (double) moved.turnDeadline().plus(turnProperties.slack()).toEpochMilli());
    }

    @Test
    void 사람이_직접_행동하면_그_자리의_연속_시간_초과만_0이_된다() {
        String id = UUID.randomUUID().toString();
        store.create(
                new GameSession(
                        id,
                        List.of(ZERO, ONE),
                        0,
                        Game.start(0),
                        Instant.now().plusSeconds(20),
                        List.of(2, 2),
                        null));
        GameSessionService service = serviceThrowing(YutResult.GAE);

        GameSession after = service.throwSticks(id, ZERO, 0).session();

        assertThat(after.timeoutStreaks()).containsExactly(0, 2);
    }

    @Test
    void 졸업으로_끝나면_마감이_없고_끝난_이유가_남고_색인_항목이_모두_사라진다() {
        List<Piece> pieces = new ArrayList<>();
        for (int piece = 0; piece < 3; piece += 1) {
            pieces.add(new Piece(piece, PieceState.FINISHED, List.of()));
        }
        pieces.add(
                new Piece(3, PieceState.ON_BOARD, IntStream.rangeClosed(0, 19).boxed().toList()));
        Game almostOver =
                new Game(
                        List.of(new Side(pieces), Side.initial()),
                        0,
                        new Turn(List.of(YutResult.DO), 0, 0),
                        null);
        String id = UUID.randomUUID().toString();
        store.create(
                new GameSession(
                        id,
                        List.of(ZERO, ONE),
                        3,
                        almostOver,
                        Instant.now().plusSeconds(20),
                        List.of(0, 0),
                        null),
                Instant.now().plusSeconds(60),
                null);
        assertThat(score(DeadlineIndex.turnMember(id))).isNotNull();

        GameSession last = serviceThrowing().move(id, ZERO, 3, YutResult.DO, 3).session();

        assertThat(last.turnDeadline()).isNull();
        assertThat(last.endReason()).isEqualTo(GameEvent.GameOver.Reason.COMPLETED);
        assertThat(saved(id)).isEqualTo(last);
        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 1))).isNull();
    }

    private Double score(String member) {
        return redis.opsForZSet().score(DeadlineIndex.KEY, member);
    }

    @Test
    void 참가자가_아니면_읽지도_행동하지도_못한다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0);
        String id = created.gameId();

        assertError(() -> autowired.get(id, STRANGER), GameErrorCode.NOT_GAME_PLAYER);
        assertError(() -> autowired.throwSticks(id, STRANGER, 0), GameErrorCode.NOT_GAME_PLAYER);
        assertError(
                () -> autowired.move(id, STRANGER, 0, YutResult.DO, 0),
                GameErrorCode.NOT_GAME_PLAYER);
        assertThat(saved(id)).isEqualTo(created);
    }

    @Test
    void 참가자가_아닌_사람은_잠금을_기다리지도_잡지도_않는다() {
        String id = autowired.create(List.of(ZERO, ONE), 0).gameId();
        redis.opsForValue().set(GameLock.key(id), "처리 중인 요청", Duration.ofMinutes(1));

        // 잠금까지 갔다면 GAME_BUSY가 났을 것이다.
        assertError(() -> autowired.throwSticks(id, STRANGER, 0), GameErrorCode.NOT_GAME_PLAYER);
    }

    @Test
    void 없는_게임은_찾을_수_없고_잠금_키도_만들지_않는다() {
        for (String id : new String[] {UUID.randomUUID().toString(), "1", "x}:lock"}) {
            assertError(() -> autowired.get(id, ZERO), GameErrorCode.GAME_NOT_FOUND);
            assertError(() -> autowired.throwSticks(id, ZERO, 0), GameErrorCode.GAME_NOT_FOUND);
            assertThat(redis.hasKey(GameLock.key(id))).isFalse();
        }
    }

    @Test
    void 같은_결과가_두_개_쌓였을_때_두_번_누른_이동은_한_번만_반영된다() {
        GameSessionService service = serviceThrowing(YutResult.YUT, YutResult.YUT, YutResult.GAE);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        for (int seq = 0; seq < 3; seq += 1) {
            service.throwSticks(id, ZERO, seq);
        }
        GameSession once = service.move(id, ZERO, 3, YutResult.YUT, 0).session();

        assertError(
                () -> service.move(id, ZERO, 3, YutResult.YUT, 0), GameErrorCode.GAME_STATE_STALE);

        assertThat(saved(id)).isEqualTo(once);
        assertThat(once.game().turn().pending()).containsExactly(YutResult.YUT, YutResult.GAE);
    }

    @Test
    void 아직_없는_앞선_상태_번호도_거절한다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0);

        assertError(
                () -> autowired.throwSticks(created.gameId(), ZERO, 1),
                GameErrorCode.GAME_STATE_STALE);
        assertThat(saved(created.gameId())).isEqualTo(created);
    }

    @Test
    void 규칙에_어긋난_행동은_아무것도_바꾸지_않고_잠금을_푼다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0);
        String id = created.gameId();

        assertRule(() -> autowired.throwSticks(id, ONE, 0), GameRuleException.Reason.NOT_YOUR_TURN);
        assertRule(
                () -> autowired.move(id, ZERO, 0, YutResult.DO, 0),
                GameRuleException.Reason.NOT_MOVE_PHASE);

        assertThat(saved(id)).isEqualTo(created);
        assertThat(redis.hasKey(GameLock.key(id))).isFalse();
    }

    @Test
    void 같은_던지기를_동시에_여러_번_보내면_하나만_반영된다() throws Exception {
        int requests = 8;
        AtomicInteger throwCount = new AtomicInteger();
        Thrower slow =
                () -> {
                    throwCount.incrementAndGet();
                    sleep(Duration.ofMillis(100)); // 처리하는 동안 다른 요청이 밀려들게 한다.
                    return YutResult.DO;
                };
        // 느린 CI에서도 GAME_BUSY가 섞이지 않게 넉넉히 기다린다.
        GameSessionService service = newService(store, lockWaiting(Duration.ofSeconds(20)), slow);

        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            for (int round = 0; round < 3; round += 1) {
                String id = service.create(List.of(ZERO, ONE), 0).gameId();
                throwCount.set(0);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<String>> futures =
                        IntStream.range(0, requests)
                                .mapToObj(
                                        i ->
                                                pool.submit(
                                                        () -> {
                                                            start.await();
                                                            return outcome(
                                                                    () ->
                                                                            service.throwSticks(
                                                                                    id, ZERO, 0));
                                                        }))
                                .toList();
                start.countDown();
                List<String> outcomes = new ArrayList<>();
                for (Future<String> future : futures) {
                    outcomes.add(future.get(60, TimeUnit.SECONDS));
                }

                assertThat(outcomes).filteredOn("OK"::equals).hasSize(1);
                assertThat(outcomes)
                        .filteredOn(GameErrorCode.GAME_STATE_STALE.code()::equals)
                        .hasSize(requests - 1);
                assertThat(throwCount).hasValue(1);
                assertThat(saved(id).seq()).isEqualTo(1);
            }
        }
    }

    @Test
    void 다른_요청이_처리_중이면_반영하지_않고_남의_잠금을_그대로_둔다() {
        GameSession created = autowired.create(List.of(ZERO, ONE), 0);
        String id = created.gameId();
        redis.opsForValue().set(GameLock.key(id), "처리 중인 요청", Duration.ofMinutes(1));
        GameSessionService impatient =
                newService(store, lockWaiting(Duration.ofMillis(100)), () -> YutResult.DO);

        assertError(() -> impatient.throwSticks(id, ZERO, 0), GameErrorCode.GAME_BUSY);

        assertThat(saved(id)).isEqualTo(created);
        assertThat(redis.opsForValue().get(GameLock.key(id))).isEqualTo("처리 중인 요청");
    }

    @Test
    void 처리_중에_잠금이_만료되면_저장하지_않는다() {
        String id = autowired.create(List.of(ZERO, ONE), 0).gameId();
        GameSession before = saved(id);
        GameSessionService service =
                newService(
                        store,
                        lock,
                        () -> {
                            redis.delete(GameLock.key(id)); // 만료된 것과 같은 상황
                            return YutResult.DO;
                        });

        assertError(() -> service.throwSticks(id, ZERO, 0), GameErrorCode.GAME_BUSY);

        assertThat(saved(id)).isEqualTo(before);
    }

    @Test
    void 만료된_사이_다른_요청이_잠갔으면_덮어쓰지도_그_잠금을_풀지도_않는다() {
        String id = autowired.create(List.of(ZERO, ONE), 0).gameId();
        GameSession before = saved(id);
        GameSessionService service =
                newService(
                        store,
                        lock,
                        () -> {
                            redis.opsForValue()
                                    .set(GameLock.key(id), "다음 요청", Duration.ofMinutes(1));
                            return YutResult.DO;
                        });

        assertError(() -> service.throwSticks(id, ZERO, 0), GameErrorCode.GAME_BUSY);

        assertThat(saved(id)).isEqualTo(before);
        assertThat(redis.opsForValue().get(GameLock.key(id))).isEqualTo("다음 요청");
    }

    @Test
    void 진행_중인_게임은_행동할_때마다_보관_시간을_다시_센다() {
        GameSessionService service = serviceThrowing(YutResult.DO);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        assertTtlAbout(id, properties.activeTtl());
        redis.expire(GameStateStore.key(id), Duration.ofSeconds(30));

        service.throwSticks(id, ZERO, 0);

        assertTtlAbout(id, properties.activeTtl());
    }

    @Test
    void 끝난_게임은_저장할_때까지_보관하고_그동안_결과를_읽을_수_있다() {
        // 자리 0의 말 셋은 이미 났고, 마지막 말이 출발점 바로 앞(19)에 있다.
        List<Piece> pieces = new ArrayList<>();
        for (int piece = 0; piece < 3; piece += 1) {
            pieces.add(new Piece(piece, PieceState.FINISHED, List.of()));
        }
        pieces.add(
                new Piece(3, PieceState.ON_BOARD, IntStream.rangeClosed(0, 19).boxed().toList()));
        Game almostOver =
                new Game(List.of(new Side(pieces), Side.initial()), 0, Turn.start(), null);
        String id = UUID.randomUUID().toString();
        store.create(new GameSession(id, List.of(ZERO, ONE), 40, almostOver));
        GameSessionService service = serviceThrowing(YutResult.DO);
        service.throwSticks(id, ZERO, 40);

        GameSessionService.Applied last = service.move(id, ZERO, 41, YutResult.DO, 3);

        assertThat(last.session().game().winnerSeat()).isZero();
        assertThat(last.events())
                .last()
                .isEqualTo(new GameEvent.GameOver(0, GameEvent.GameOver.Reason.COMPLETED));
        assertTtlAbout(id, recordProperties.unsavedTtl());
        assertThat(service.get(id, ONE)).isEqualTo(last.session());
        assertRule(() -> service.throwSticks(id, ONE, 42), GameRuleException.Reason.GAME_OVER);
        assertTtlAbout(id, recordProperties.unsavedTtl());
    }

    @Test
    void 저장한_뒤에_잠금을_풀지_못해도_행동은_성공이다() {
        String id = autowired.create(List.of(ZERO, ONE), 0).gameId();
        GameLock failing = Mockito.spy(lock);
        Mockito.doThrow(new IllegalStateException("Redis 연결 끊김"))
                .when(failing)
                .release(Mockito.anyString(), Mockito.anyString());
        GameSessionService service = newService(store, failing, () -> YutResult.DO);

        GameSessionService.Applied applied = service.throwSticks(id, ZERO, 0);

        assertThat(saved(id)).isEqualTo(applied.session());
        // 남은 잠금은 만료 시간이 지나면 풀린다.
        assertThat(redis.getExpire(GameLock.key(id), TimeUnit.MILLISECONDS)).isPositive();
    }

    private GameSessionService newService(GameStateStore s, GameLock l, Thrower t) {
        return newService(s, l, t, Clock.systemUTC());
    }

    private GameSessionService newService(GameStateStore s, GameLock l, Thrower t, Clock clock) {
        return new GameSessionService(
                s,
                l,
                t,
                clock,
                turnProperties,
                presenceProperties,
                new GamePresence(redis, s, properties, presenceProperties, clock),
                index,
                event -> {},
                new ActiveGames(redis, s, properties));
    }

    private GameSessionService serviceThrowing(YutResult... results) {
        Deque<YutResult> queue = new ArrayDeque<>(List.of(results));
        return newService(store, lock, queue::remove);
    }

    private GameLock lockWaiting(Duration wait) {
        return new GameLock(
                redis,
                new GameStateProperties(
                        properties.activeTtl(),
                        properties.finishedTtl(),
                        Duration.ofSeconds(30),
                        wait));
    }

    private GameSession saved(String gameId) {
        return store.find(gameId).orElseThrow();
    }

    private void assertTtlAbout(String gameId, Duration expected) {
        assertThat(redis.getExpire(GameStateStore.key(gameId), TimeUnit.SECONDS))
                .isBetween(expected.toSeconds() - 20, expected.toSeconds());
    }

    private static void assertError(ThrowingCallable call, GameErrorCode code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static void assertRule(ThrowingCallable call, GameRuleException.Reason reason) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        GameRuleException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    /** 동시 요청의 결과: 성공이면 "OK", 거절이면 오류 코드. 그 밖의 예외는 테스트를 실패시킨다. */
    private static String outcome(Runnable action) {
        try {
            action.run();
            return "OK";
        } catch (BusinessException e) {
            return e.getErrorCode().code();
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
