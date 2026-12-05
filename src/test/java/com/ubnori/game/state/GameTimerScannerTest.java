package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Thrower;
import com.ubnori.game.engine.YutResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 마감 검사기를 실제 Redis와 테스트 시계로 확인한다. 예약 실행은 꺼져 있고 {@code scanOnce()}를 직접 부른다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameTimerScannerTest {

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
    private GamePresence presence;

    /** 다른 테스트가 만든 항목이 이 테스트의 "지난 항목"에 섞이지 않게 색인을 비운다. 테스트는 한 번에 하나씩 돈다. */
    @BeforeEach
    @AfterEach
    void clearIndex() {
        redis.delete(DeadlineIndex.KEY);
    }

    @BeforeEach
    void setUp() {
        presence = new GamePresence(redis, store, stateProperties, presenceProperties, clock);
    }

    private GameSessionService service(Thrower thrower) {
        return new GameSessionService(
                store,
                lock,
                thrower,
                clock,
                TURN,
                presenceProperties,
                presence,
                index,
                event -> {
                    if (event instanceof GameActionApplied applied) {
                        published.add(applied);
                    }
                },
                new ActiveGames(redis, store, stateProperties));
    }

    private GameTimerScanner scanner(GameSessionService service) {
        return new GameTimerScanner(index, service, clock);
    }

    private GameSession saved(String id) {
        return store.find(id).orElseThrow();
    }

    private Double score(String member) {
        return redis.opsForZSet().score(DeadlineIndex.KEY, member);
    }

    private void pastDeadline() {
        clock.advance(TURN.limit().plus(TURN.slack()));
    }

    @Test
    void 마감이_지난_차례는_서버가_대신_행동한다() {
        GameSessionService service = service(() -> YutResult.GAE);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        pastDeadline();

        scanner(service).scanOnce();

        GameSession after = saved(id);
        assertThat(after.seq()).isEqualTo(1);
        assertThat(after.timeoutStreaks()).containsExactly(1, 0);
        assertThat(published).hasSize(1);
    }

    @Test
    void 아직_안_지난_항목은_건드리지_않는다() {
        GameSessionService service = service(() -> YutResult.GAE);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        clock.advance(TURN.limit());

        assertThat(scanner(service).scanOnce()).isZero();

        assertThat(saved(id).seq()).isZero();
        assertThat(score(DeadlineIndex.turnMember(id))).isNotNull();
        assertThat(published).isEmpty();
    }

    @Test
    void 이탈_마감이_닿으면_접속을_확인하고_기권패_시킨다() {
        GameSessionService service = service(() -> YutResult.GAE);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        presence.join(id, ZERO, "a");
        presence.join(id, ONE, "b");
        presence.leave(id, ONE, "b");
        clock.advance(presenceProperties.grace().plusSeconds(1));
        presence.refresh(id, ZERO, "a");

        scanner(service).scanOnce();

        GameSession after = saved(id);
        assertThat(after.game().winnerSeat()).isZero();
        assertThat(after.endReason()).isEqualTo(GameEvent.GameOver.Reason.ABSENT_FORFEIT);
    }

    @Test
    void 서버_둘이_동시에_검사해도_반영과_알림은_한_번이다() throws Exception {
        GameSessionService one = service(() -> YutResult.GAE);
        GameSessionService two = service(() -> YutResult.GAE);
        String id = one.create(List.of(ZERO, ONE), 0).gameId();
        pastDeadline();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (GameSessionService s : List.of(one, two)) {
                futures.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    return scanner(s).scanOnce();
                                }));
            }
            start.countDown();
            for (Future<Integer> f : futures) {
                f.get();
            }
        }

        assertThat(saved(id).seq()).isEqualTo(1);
        assertThat(published).hasSize(1);
    }

    @Test
    void 서버를_다시_띄워도_색인에_남은_항목을_처리한다() {
        String id = service(() -> YutResult.GAE).create(List.of(ZERO, ONE), 0).gameId();
        pastDeadline();

        // 만든 서버는 사라지고, 새 서버(새 객체)가 같은 Redis를 본다.
        scanner(service(() -> YutResult.GAE)).scanOnce();

        assertThat(saved(id).seq()).isEqualTo(1);
    }

    @Test
    void 없는_판과_끝난_판의_항목은_지운다() {
        GameSessionService service = service(() -> YutResult.GAE);
        String missing = UUID.randomUUID().toString();
        index.add(DeadlineIndex.turnMember(missing), clock.instant().minusSeconds(1));
        index.add(DeadlineIndex.absentMember(missing, 1), clock.instant().minusSeconds(1));

        scanner(service).scanOnce();

        assertThat(score(DeadlineIndex.turnMember(missing))).isNull();
        assertThat(score(DeadlineIndex.absentMember(missing, 1))).isNull();
    }

    @Test
    void 모양이_이상한_항목은_지운다() {
        GameSessionService service = service(() -> YutResult.GAE);
        index.add("엉터리", clock.instant().minusSeconds(1));
        index.add("ABSENT:" + UUID.randomUUID() + ":7", clock.instant().minusSeconds(1));
        index.add("TURN:", clock.instant().minusSeconds(1));

        scanner(service).scanOnce();

        assertThat(redis.opsForZSet().zCard(DeadlineIndex.KEY)).isZero();
    }

    @Test
    void 한_항목이_예외를_던져도_다른_항목은_처리하고_그_항목은_5초_미룬다() {
        AtomicInteger calls = new AtomicInteger();
        Thrower failsOnce =
                () -> {
                    if (calls.getAndIncrement() == 0) {
                        throw new IllegalStateException("독 항목");
                    }
                    return YutResult.GAE;
                };
        GameSessionService service = service(failsOnce);
        String poison = service.create(List.of(ZERO, ONE), 0).gameId();
        clock.advance(Duration.ofSeconds(1));
        String healthy = service.create(List.of(ZERO, ONE), 0).gameId();
        clock.advance(TURN.limit().plus(TURN.slack()));

        int handled = scanner(service).scanOnce();

        assertThat(saved(healthy).seq()).isEqualTo(1);
        assertThat(saved(poison).seq()).isZero();
        assertThat(score(DeadlineIndex.turnMember(poison)))
                .isEqualTo((double) clock.instant().plusSeconds(5).toEpochMilli());
        assertThat(handled).isEqualTo(1);
        assertThat(redis.hasKey(GameLock.key(poison))).isFalse();
    }

    @Test
    void 잠금을_못_잡으면_항목을_그대로_두고_다음에_다시_한다() {
        GameSessionService service = service(() -> YutResult.GAE);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        pastDeadline();
        Double before = score(DeadlineIndex.turnMember(id));
        redis.opsForValue().set(GameLock.key(id), "처리 중", Duration.ofMinutes(1));

        scanner(service).scanOnce();

        assertThat(saved(id).seq()).isZero();
        assertThat(score(DeadlineIndex.turnMember(id))).isEqualTo(before);

        redis.delete(GameLock.key(id));
        scanner(service).scanOnce();
        assertThat(saved(id).seq()).isEqualTo(1);
    }

    @Test
    void 한_번에_최대_50개까지만_처리한다() {
        GameSessionService service = service(() -> YutResult.GAE);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 55; i += 1) {
            ids.add(service.create(List.of(ZERO, ONE), 0).gameId());
        }
        pastDeadline();
        GameTimerScanner scanner = scanner(service);

        assertThat(scanner.scanOnce()).isEqualTo(50);
        assertThat(scanner.scanOnce()).isEqualTo(5);
        assertThat(scanner.scanOnce()).isZero();
        assertThat(ids).allSatisfy(id -> assertThat(saved(id).seq()).isEqualTo(1));
    }

    @Test
    void 정리한_뒤에도_색인에_남은_차례_항목은_상태의_마감_점수를_따른다() {
        GameSessionService service = service(() -> YutResult.GAE);
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        pastDeadline();

        scanner(service).scanOnce();

        Instant newDeadline = saved(id).turnDeadline();
        assertThat(score(DeadlineIndex.turnMember(id)))
                .isEqualTo((double) newDeadline.plus(TURN.slack()).toEpochMilli());
    }
}
