package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 상태 저장과 마감 색인이 함께 바뀌는지 실제 Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameStateStoreTest {

    private static final Instant BASE = Instant.parse("2200-02-01T00:00:00Z");

    @Autowired GameStateStore store;
    @Autowired GameLock lock;
    @Autowired GameTurnProperties turn;
    @Autowired StringRedisTemplate redis;

    private final String id = UUID.randomUUID().toString();

    @AfterEach
    void cleanUp() {
        redis.opsForZSet()
                .remove(
                        DeadlineIndex.KEY,
                        DeadlineIndex.turnMember(id),
                        DeadlineIndex.absentMember(id, 0),
                        DeadlineIndex.absentMember(id, 1));
        redis.opsForZSet().remove(FinishedGames.KEY, id);
    }

    private static GameLogEntry entry() {
        return GameLogEntry.of(
                1, false, BASE, List.of(new GameEvent.Thrown(0, YutResult.DO, Turn.start())));
    }

    private GameSession running(Instant deadline) {
        return new GameSession(
                id, List.of(1L, 2L), 0, Game.start(0), deadline, List.of(0, 0), null);
    }

    private Double score(String member) {
        return redis.opsForZSet().score(DeadlineIndex.KEY, member);
    }

    private static double ms(Instant instant) {
        return instant.toEpochMilli();
    }

    @Test
    void 새_게임은_상태와_함께_차례_마감과_두_자리의_이탈_마감을_올린다() {
        Instant deadline = BASE.plusSeconds(20);
        Instant absentDue = BASE.plusSeconds(60);

        assertThat(store.create(running(deadline), absentDue, GameLogEntry.start(BASE))).isTrue();

        assertThat(store.find(id)).isPresent();
        assertThat(score(DeadlineIndex.turnMember(id))).isEqualTo(ms(deadline.plus(turn.slack())));
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isEqualTo(ms(absentDue));
        assertThat(score(DeadlineIndex.absentMember(id, 1))).isEqualTo(ms(absentDue));
    }

    @Test
    void 이미_있는_게임이면_상태도_색인도_바꾸지_않는다() {
        store.create(running(BASE.plusSeconds(20)), BASE.plusSeconds(60), GameLogEntry.start(BASE));

        assertThat(
                        store.create(
                                running(BASE.plusSeconds(99)),
                                BASE.plusSeconds(99),
                                GameLogEntry.start(BASE)))
                .isFalse();

        assertThat(score(DeadlineIndex.turnMember(id)))
                .isEqualTo(ms(BASE.plusSeconds(20).plus(turn.slack())));
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isEqualTo(ms(BASE.plusSeconds(60)));
    }

    @Test
    void 마감이_없는_게임은_차례_마감을_올리지_않고_이탈_마감도_없으면_올리지_않는다() {
        assertThat(store.create(running(null))).isTrue();

        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isNull();
    }

    @Test
    void 잠금을_쥐고_저장하면_차례_마감_점수가_새_마감으로_바뀐다() {
        store.create(running(BASE.plusSeconds(20)), BASE.plusSeconds(60), GameLogEntry.start(BASE));
        String token = lock.acquire(id).orElseThrow();

        GameSession next =
                running(BASE.plusSeconds(20))
                        .next(Game.start(1), BASE.plusSeconds(45), List.of(0, 0), null);
        assertThat(store.saveIfLocked(next, token, entry())).isTrue();

        assertThat(score(DeadlineIndex.turnMember(id)))
                .isEqualTo(ms(BASE.plusSeconds(45).plus(turn.slack())));
        assertThat(store.find(id)).contains(next);
        // 이탈 마감은 저장이 건드리지 않는다(접속 기록이 관리한다).
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isEqualTo(ms(BASE.plusSeconds(60)));
    }

    @Test
    void 잠금이_없으면_상태도_색인도_바뀌지_않는다() {
        store.create(running(BASE.plusSeconds(20)), BASE.plusSeconds(60), GameLogEntry.start(BASE));
        GameSession next =
                running(BASE.plusSeconds(20))
                        .next(Game.start(1), BASE.plusSeconds(45), List.of(0, 0), null);

        assertThat(store.saveIfLocked(next, "남의 토큰", entry())).isFalse();

        assertThat(store.find(id).orElseThrow().seq()).isZero();
        assertThat(score(DeadlineIndex.turnMember(id)))
                .isEqualTo(ms(BASE.plusSeconds(20).plus(turn.slack())));
    }

    @Test
    void 마감이_없어진_저장은_차례_마감_항목을_지운다() {
        store.create(running(BASE.plusSeconds(20)), BASE.plusSeconds(60), GameLogEntry.start(BASE));
        String token = lock.acquire(id).orElseThrow();
        GameSession next =
                running(BASE.plusSeconds(20)).next(Game.start(1), null, List.of(0, 0), null);

        assertThat(store.saveIfLocked(next, token, entry())).isTrue();

        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isNotNull();
    }

    @Test
    void 끝난_게임은_그_판의_색인_항목을_모두_지우고_저장할_때까지_보관한다() {
        store.create(running(BASE.plusSeconds(20)), BASE.plusSeconds(60), GameLogEntry.start(BASE));
        String token = lock.acquire(id).orElseThrow();
        Game over = Game.start(0).forfeit(1, GameEvent.GameOver.Reason.IDLE_FORFEIT).game();
        GameSession finished =
                running(BASE.plusSeconds(20))
                        .next(over, null, List.of(0, 1), GameEvent.GameOver.Reason.IDLE_FORFEIT);

        assertThat(store.saveIfLocked(finished, token, entry())).isTrue();

        assertThat(score(DeadlineIndex.turnMember(id))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 0))).isNull();
        assertThat(score(DeadlineIndex.absentMember(id, 1))).isNull();
        assertThat(redis.getExpire(GameStateStore.key(id)))
                .isGreaterThan(Duration.ofMinutes(10).toSeconds())
                .isLessThanOrEqualTo(Duration.ofDays(7).toSeconds());
    }
}
