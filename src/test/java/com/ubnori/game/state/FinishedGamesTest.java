package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.GameRuleException;
import com.ubnori.game.engine.YutResult;
import com.ubnori.global.exception.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 수 기록과 저장 대기 목록을 실제 Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class FinishedGamesTest {

    private static final long ZERO = 10L;
    private static final long ONE = 20L;

    @Autowired GameSessionService service;
    @Autowired FinishedGames finishedGames;
    @Autowired GameStateStore store;
    @Autowired GameLock lock;
    @Autowired GameStateProperties stateProperties;
    @Autowired GameTurnProperties turnProperties;
    @Autowired GamePresenceProperties presenceProperties;
    @Autowired GameRecordProperties recordProperties;
    @Autowired DeadlineIndex index;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    @AfterEach
    void clearList() {
        redis.delete(FinishedGames.KEY);
    }

    @Test
    void 행동마다_수_기록이_상태_번호_순서로_쌓인다() {
        GameSessionService scripted = serviceThrowing(YutResult.GAE);
        String id = scripted.create(List.of(ZERO, ONE), 0).gameId();
        scripted.throwSticks(id, ZERO, 0);

        scripted.move(id, ZERO, 1, YutResult.GAE, 0);

        List<GameLogEntry> log = log(id);
        assertThat(log)
                .extracting(GameLogEntry::kind)
                .containsExactly(
                        GameLogEntry.Kind.START, GameLogEntry.Kind.THROW, GameLogEntry.Kind.MOVE);
        assertThat(log).extracting(GameLogEntry::seq).containsExactly(0L, 1L, 2L);
        assertThat(log).extracting(GameLogEntry::auto).containsOnly(false);
        assertThat(log).extracting(GameLogEntry::at).doesNotContainNull().isSorted();
        assertThat(log.get(2).pieceIds()).containsExactly(0);
        assertThat(log.get(2).toNode()).isEqualTo(2);
        assertTtlAbout(GameStateStore.logKey(id), stateProperties.activeTtl());
    }

    @Test
    void 서버가_대신_한_행동은_표시된다() {
        String id = service.create(List.of(ZERO, ONE), 0).gameId();

        service.runTurnTimeout(id, later());

        assertThat(log(id)).last().extracting(GameLogEntry::auto).isEqualTo(true);
    }

    @Test
    void 거절된_행동은_남지_않는다() {
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        GameSession after = service.throwSticks(id, ZERO, 0).session();
        int size = log(id).size();
        long wrongUser = after.game().currentSeat() == 0 ? ONE : ZERO;

        assertThatThrownBy(() -> service.throwSticks(id, ZERO, 0))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.throwSticks(id, wrongUser, 1))
                .isInstanceOf(GameRuleException.class);
        assertThat(store.saveIfLocked(after, "남의 토큰", GameLogEntry.start(Instant.now()))).isFalse();
        assertThat(store.create(after, null, GameLogEntry.start(Instant.now()))).isFalse();

        assertThat(log(id)).hasSize(size);
    }

    @Test
    void 끝난_판은_목록에_오르고_상태와_기록을_길게_보관한다() {
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        Instant endedAt = later();

        GameSessionService.Applied last = service.runAbsence(id, 0, endedAt).orElseThrow();

        assertThat(finishedGames.due(endedAt.minusMillis(1), 10)).isEmpty();
        assertThat(finishedGames.due(endedAt, 10)).containsExactly(id);
        assertTtlAbout(GameStateStore.key(id), recordProperties.unsavedTtl());
        assertTtlAbout(GameStateStore.logKey(id), recordProperties.unsavedTtl());
        FinishedGame finished = finishedGames.find(id).orElseThrow();
        assertThat(finished.session()).isEqualTo(last.session());
        assertThat(finished.log())
                .last()
                .extracting(GameLogEntry::kind)
                .isEqualTo(GameLogEntry.Kind.FORFEIT);
        assertThat(finished.log()).last().extracting(GameLogEntry::at).isEqualTo(endedAt);
    }

    @Test
    void 진행_중인_판은_목록에_없다() {
        String id = service.create(List.of(ZERO, ONE), 0).gameId();

        service.throwSticks(id, ZERO, 0);

        assertThat(finishedGames.due(Instant.now().plus(Duration.ofDays(365)), 10)).isEmpty();
    }

    @Test
    void 저장_처리하면_기록을_지우고_상태는_짧게_보관한다() {
        String id = ended();

        finishedGames.markSaved(id);
        finishedGames.markSaved(id);

        assertThat(redis.hasKey(GameStateStore.logKey(id))).isFalse();
        assertTtlAbout(GameStateStore.key(id), stateProperties.finishedTtl());
        assertThat(finishedGames.due(later().plus(Duration.ofDays(1)), 10)).isEmpty();
    }

    @Test
    void 미루면_그_시각_뒤에_다시_나온다() {
        String id = ended();
        Instant next = later().plus(Duration.ofSeconds(30));

        finishedGames.postpone(id, next);

        assertThat(finishedGames.due(next.minusMillis(1), 10)).isEmpty();
        assertThat(finishedGames.due(next, 10)).containsExactly(id);
    }

    @Test
    void 미루기는_목록에_없는_판을_되살리지_않는다() {
        finishedGames.postpone(UUID.randomUUID().toString(), Instant.now());

        assertThat(redis.hasKey(FinishedGames.KEY)).isFalse();
    }

    @Test
    void 목록에서_빼면_다시_나오지_않는다() {
        String id = ended();

        finishedGames.drop(id);

        assertThat(finishedGames.due(later().plus(Duration.ofDays(1)), 10)).isEmpty();
    }

    @Test
    void 상태가_없는_판은_찾지_못한다() {
        assertThat(finishedGames.find(UUID.randomUUID().toString())).isEmpty();
    }

    private String ended() {
        String id = service.create(List.of(ZERO, ONE), 0).gameId();
        service.runAbsence(id, 0, later()).orElseThrow();
        return id;
    }

    /** 이탈 유예와 차례 마감이 모두 지난 시각. */
    private static Instant later() {
        return Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MILLIS);
    }

    private List<GameLogEntry> log(String gameId) {
        return finishedGames.find(gameId).orElseThrow().log();
    }

    private void assertTtlAbout(String key, Duration expected) {
        assertThat(redis.getExpire(key, TimeUnit.SECONDS))
                .isBetween(expected.toSeconds() - 20, expected.toSeconds());
    }

    private GameSessionService serviceThrowing(YutResult... results) {
        Deque<YutResult> queue = new ArrayDeque<>(List.of(results));
        Clock clock = Clock.systemUTC();
        return new GameSessionService(
                store,
                lock,
                queue::remove,
                clock,
                turnProperties,
                presenceProperties,
                new GamePresence(redis, store, stateProperties, presenceProperties, clock),
                index,
                event -> {},
                new ActiveGames(redis, store, stateProperties));
    }
}
