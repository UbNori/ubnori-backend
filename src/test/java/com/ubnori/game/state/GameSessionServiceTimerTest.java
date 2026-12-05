package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.global.exception.BusinessException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 시간 초과 자동 진행과 이탈 기권을 실제 Redis와 테스트 시계로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameSessionServiceTimerTest {

    private static final long ZERO = 10L;
    private static final long ONE = 20L;

    private static final GameTurnProperties TURN =
            new GameTurnProperties(Duration.ofSeconds(20), Duration.ofSeconds(1), 3);

    @Autowired GameStateStore store;
    @Autowired GameLock lock;
    @Autowired GameStateProperties stateProperties;
    @Autowired GamePresenceProperties presenceProperties;
    @Autowired DeadlineIndex index;
    @Autowired StringRedisTemplate redis;

    private final TestClock clock = new TestClock();
    private final List<GameActionApplied> published = new CopyOnWriteArrayList<>();
    private final List<Boolean> lockHeldWhenPublished = new CopyOnWriteArrayList<>();
    private final ConcurrentLinkedQueue<YutResult> results = new ConcurrentLinkedQueue<>();
    private GamePresence presence;
    private GameSessionService service;

    @BeforeEach
    void setUp() {
        presence = new GamePresence(redis, store, stateProperties, presenceProperties, clock);
        service =
                new GameSessionService(
                        store,
                        lock,
                        () -> {
                            YutResult next = results.poll();
                            return next == null ? YutResult.GAE : next;
                        },
                        clock,
                        TURN,
                        presenceProperties,
                        presence,
                        index,
                        event -> {
                            if (event instanceof GameActionApplied applied) {
                                lockHeldWhenPublished.add(
                                        redis.hasKey(GameLock.key(applied.gameId())));
                                published.add(applied);
                            }
                        },
                        new ActiveGames(redis, store, stateProperties));
    }

    private String newGame() {
        return service.create(List.of(ZERO, ONE), 0).gameId();
    }

    private GameSession saved(String id) {
        return store.find(id).orElseThrow();
    }

    private void pastDeadline() {
        clock.advance(TURN.limit().plus(TURN.slack()));
    }

    private Double score(String member) {
        return redis.opsForZSet().score(DeadlineIndex.KEY, member);
    }

    private Instant now() {
        return clock.instant();
    }

    @Test
    void 마감과_허용_시간_전에는_아무_일도_없다() {
        String id = newGame();
        clock.advance(TURN.limit());

        assertThat(service.runTurnTimeout(id, now())).isEmpty();

        assertThat(saved(id).seq()).isZero();
        assertThat(published).isEmpty();
    }

    @Test
    void 던지기_단계의_시간_초과는_서버가_대신_던진다() {
        String id = newGame();
        results.add(YutResult.GAE);
        pastDeadline();

        GameSessionService.Applied applied = service.runTurnTimeout(id, now()).orElseThrow();

        GameSession after = applied.session();
        assertThat(after.seq()).isEqualTo(1);
        assertThat(applied.events()).hasExactlyElementsOfTypes(GameEvent.Thrown.class);
        assertThat(after.game().turn().pending()).containsExactly(YutResult.GAE);
        assertThat(after.timeoutStreaks()).containsExactly(1, 0);
        assertThat(after.turnDeadline()).isAfter(now().plus(TURN.limit()).minusSeconds(1));
        assertThat(saved(id)).isEqualTo(after);
        assertThat(published).hasSize(1);
        assertThat(published.getFirst().auto()).isTrue();
        assertThat(published.getFirst().applied()).isEqualTo(applied);
    }

    @Test
    void 이동_단계의_시간_초과는_먼저_쌓인_결과를_가장_앞선_말에_쓴다() {
        String id = newGame();
        results.add(YutResult.GAE);
        pastDeadline();
        service.runTurnTimeout(id, now());
        pastDeadline();

        GameSessionService.Applied applied = service.runTurnTimeout(id, now()).orElseThrow();

        assertThat(applied.events())
                .hasExactlyElementsOfTypes(GameEvent.Moved.class, GameEvent.TurnChanged.class);
        GameSession after = applied.session();
        assertThat(after.seq()).isEqualTo(2);
        assertThat(after.game().side(0).piece(0).node()).isEqualTo(2);
        assertThat(after.game().currentSeat()).isEqualTo(1);
        assertThat(after.timeoutStreaks()).containsExactly(2, 0);
    }

    @Test
    void 연속_세_번째_시간_초과는_기권패다() {
        String id = UUID.randomUUID().toString();
        store.create(seeded(id, Game.start(0), List.of(2, 0), now().minusSeconds(30)));

        GameSessionService.Applied applied = service.runTurnTimeout(id, now()).orElseThrow();

        GameSession after = applied.session();
        assertThat(after.game().isOver()).isTrue();
        assertThat(after.game().winnerSeat()).isEqualTo(1);
        assertThat(after.endReason()).isEqualTo(GameEvent.GameOver.Reason.IDLE_FORFEIT);
        assertThat(after.timeoutStreaks()).containsExactly(3, 0);
        assertThat(after.turnDeadline()).isNull();
        assertThat(applied.events())
                .containsExactly(new GameEvent.GameOver(1, GameEvent.GameOver.Reason.IDLE_FORFEIT));
        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
        assertThat(published).hasSize(1);
        assertThat(published.getFirst().auto()).isTrue();
    }

    @Test
    void 사이에_사람이_행동하면_연속_횟수가_처음부터_다시_센다() {
        String id = UUID.randomUUID().toString();
        store.create(seeded(id, Game.start(0), List.of(2, 0), now().plusSeconds(20)));
        results.add(YutResult.GAE);
        service.throwSticks(id, ZERO, 0);
        assertThat(saved(id).timeoutStreaks()).containsExactly(0, 0);
        pastDeadline();

        GameSession after = service.runTurnTimeout(id, now()).orElseThrow().session();

        assertThat(after.game().isOver()).isFalse();
        assertThat(after.timeoutStreaks()).containsExactly(1, 0);
    }

    @Test
    void 끝난_게임은_아무_일도_없고_차례_항목이_정리된다() {
        String id = UUID.randomUUID().toString();
        Game over = Game.start(0).forfeit(1, GameEvent.GameOver.Reason.IDLE_FORFEIT).game();
        store.create(
                new GameSession(
                        id,
                        List.of(ZERO, ONE),
                        4,
                        over,
                        null,
                        List.of(0, 0),
                        GameEvent.GameOver.Reason.IDLE_FORFEIT));
        index.add(DeadlineIndex.turnMember(id), now().minusSeconds(5));

        assertThat(service.runTurnTimeout(id, now())).isEmpty();

        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
        assertThat(saved(id).seq()).isEqualTo(4);
        assertThat(published).isEmpty();
    }

    @Test
    void 없는_게임의_항목은_지운다() {
        String id = UUID.randomUUID().toString();
        index.add(DeadlineIndex.turnMember(id), now().minusSeconds(5));

        assertThat(service.runTurnTimeout(id, now())).isEmpty();

        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
    }

    @Test
    void 낡은_색인_점수는_상태의_마감으로_바로잡는다() {
        String id = newGame();
        index.add(DeadlineIndex.turnMember(id), now().minusSeconds(5));

        assertThat(service.runTurnTimeout(id, now())).isEmpty();

        assertThat(score(DeadlineIndex.turnMember(id)))
                .isEqualTo((double) saved(id).turnDeadline().plus(TURN.slack()).toEpochMilli());
    }

    @Test
    void 마감이_없는_옛_게임의_차례_항목은_지운다() {
        String id = UUID.randomUUID().toString();
        store.create(new GameSession(id, List.of(ZERO, ONE), 0, Game.start(0)));
        index.add(DeadlineIndex.turnMember(id), now().minusSeconds(5));

        assertThat(service.runTurnTimeout(id, now())).isEmpty();

        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
    }

    @Test
    void 접속_중이면_이탈_마감이_닿아도_기권하지_않고_항목만_지운다() {
        String id = newGame();
        presence.join(id, ZERO, "a");
        index.add(DeadlineIndex.absentMember(id, 0), now());

        assertThat(service.runAbsence(id, 0, now())).isEmpty();

        assertThat(score(DeadlineIndex.absentMember(id, 0))).isNull();
        assertThat(saved(id).game().isOver()).isFalse();
        assertThat(published).isEmpty();
    }

    @Test
    void 낡은_호출이_닿기_전에_새_유예가_시작됐으면_기권하지_않는다() {
        String id = newGame();
        clock.advance(presenceProperties.grace());
        Instant stale = now();
        // 검사기가 항목을 집은 뒤 그 사람이 돌아왔다가 곧바로 다시 끊겼다(새 유예가 시작됨).
        clock.advance(Duration.ofSeconds(5));
        presence.join(id, ZERO, "a");
        presence.leave(id, ZERO, "a");

        assertThat(service.runAbsence(id, 0, stale)).isEmpty();

        assertThat(saved(id).game().isOver()).isFalse();
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isNotNull();
        assertThat(published).isEmpty();
    }

    @Test
    void 접속이_없으면_기권패이고_그_판의_색인_항목이_모두_사라진다() {
        String id = newGame();
        presence.join(id, ONE, "b");
        clock.advance(presenceProperties.grace());

        GameSessionService.Applied applied = service.runAbsence(id, 0, now()).orElseThrow();

        GameSession after = applied.session();
        assertThat(after.game().winnerSeat()).isEqualTo(1);
        assertThat(after.endReason()).isEqualTo(GameEvent.GameOver.Reason.ABSENT_FORFEIT);
        assertThat(after.turnDeadline()).isNull();
        assertThat(applied.events())
                .containsExactly(
                        new GameEvent.GameOver(1, GameEvent.GameOver.Reason.ABSENT_FORFEIT));
        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 1))).isNull();
        assertThat(published.getFirst().auto()).isTrue();
    }

    @Test
    void 두_자리가_모두_접속이_없으면_이탈_마감이_빠른_쪽이_진다() {
        String id = newGame();
        index.add(DeadlineIndex.absentMember(id, 0), now().plusSeconds(10));
        index.add(DeadlineIndex.absentMember(id, 1), now().plusSeconds(5));
        clock.advance(Duration.ofSeconds(30));

        // 어느 쪽 항목으로 불려도 마감이 빠른 자리(1)가 진다.
        GameSession after = service.runAbsence(id, 0, now()).orElseThrow().session();

        assertThat(after.game().winnerSeat()).isZero();
    }

    @Test
    void 두_자리의_이탈_마감이_같으면_작은_자리가_진다() {
        String id = newGame();
        clock.advance(presenceProperties.grace());

        GameSession after = service.runAbsence(id, 1, now()).orElseThrow().session();

        assertThat(after.game().winnerSeat()).isEqualTo(1);
    }

    @Test
    void 끝난_판이나_없는_판의_이탈_항목은_지운다() {
        String id = newGame();
        clock.advance(presenceProperties.grace());
        service.runAbsence(id, 0, now());
        index.add(DeadlineIndex.absentMember(id, 1), now());

        assertThat(service.runAbsence(id, 1, now())).isEmpty();
        assertThat(score(DeadlineIndex.absentMember(id, 1))).isNull();

        String missing = UUID.randomUUID().toString();
        index.add(DeadlineIndex.absentMember(missing, 0), now());
        assertThat(service.runAbsence(missing, 0, now())).isEmpty();
        assertThat(score(DeadlineIndex.absentMember(missing, 0))).isNull();
    }

    @Test
    void 사람_자동_기권_모두_잠금을_쥔_채_상태_번호_순서대로_알린다() {
        String id = newGame();
        results.add(YutResult.GAE);
        service.throwSticks(id, ZERO, 0);
        pastDeadline();
        service.runTurnTimeout(id, now());
        clock.advance(presenceProperties.grace());
        service.runAbsence(id, 0, now());

        assertThat(published)
                .extracting(e -> e.applied().session().seq())
                .containsExactly(1L, 2L, 3L);
        assertThat(published)
                .extracting(GameActionApplied::auto)
                .containsExactly(false, true, true);
        assertThat(lockHeldWhenPublished).containsOnly(true);
        assertThat(published).extracting(GameActionApplied::gameId).containsOnly(id);
        assertThat(redis.hasKey(GameLock.key(id))).isFalse();
    }

    @Test
    void 알리는_쪽이_예외를_던져도_행동은_성공이고_저장돼_있다() {
        GameSessionService throwing =
                new GameSessionService(
                        store,
                        lock,
                        () -> YutResult.GAE,
                        clock,
                        TURN,
                        presenceProperties,
                        presence,
                        index,
                        event -> {
                            throw new IllegalStateException("방송 실패");
                        },
                        new ActiveGames(redis, store, stateProperties));
        String id = throwing.create(List.of(ZERO, ONE), 0).gameId();

        GameSessionService.Applied applied = throwing.throwSticks(id, ZERO, 0);

        assertThat(saved(id)).isEqualTo(applied.session());
        assertThat(redis.hasKey(GameLock.key(id))).isFalse();
    }

    @Test
    void 마감_직후_검사기_둘과_사람의_요청이_겹쳐도_반영과_알림은_한_번이다() throws Exception {
        String id = newGame();
        pastDeadline();
        Instant at = now();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(3)) {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i += 1) {
                futures.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    return service.runTurnTimeout(id, at);
                                }));
            }
            futures.add(
                    pool.submit(
                            () -> {
                                start.await();
                                try {
                                    return service.throwSticks(id, ZERO, 0);
                                } catch (BusinessException e) {
                                    return e.getErrorCode();
                                }
                            }));
            start.countDown();
            for (Future<Object> future : futures) {
                future.get();
            }
        }

        assertThat(saved(id).seq()).isEqualTo(1);
        assertThat(published).hasSize(1);
    }

    @Test
    void 잠금을_못_잡으면_GAME_BUSY를_그대로_던진다() {
        String id = newGame();
        pastDeadline();
        redis.opsForValue().set(GameLock.key(id), "처리 중", Duration.ofMinutes(1));

        assertThatThrownBy(() -> service.runTurnTimeout(id, now()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(GameErrorCode.GAME_BUSY));
        assertThatThrownBy(() -> service.runAbsence(id, 0, now()))
                .isInstanceOf(BusinessException.class);
        assertThat(saved(id).seq()).isZero();
    }

    private GameSession seeded(String id, Game game, List<Integer> streaks, Instant deadline) {
        assertThat(game.turn()).isEqualTo(Turn.start());
        return new GameSession(
                id,
                List.of(ZERO, ONE),
                0,
                game,
                deadline.truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
                streaks,
                null);
    }
}
