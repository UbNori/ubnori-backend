package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 판 접속 기록을 실제 Redis로 확인한다. 시계는 테스트가 움직인다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GamePresenceTest {

    private static final long ZERO = 10L;
    private static final long ONE = 20L;
    private static final long STRANGER = 30L;

    @Autowired GameStateStore store;
    @Autowired GameLock lock;
    @Autowired GameStateProperties stateProperties;
    @Autowired GamePresenceProperties properties;
    @Autowired StringRedisTemplate redis;

    private final TestClock clock = new TestClock();
    private final String id = UUID.randomUUID().toString();
    private GamePresence presence;

    @BeforeEach
    void setUp() {
        presence = new GamePresence(redis, store, stateProperties, properties, clock);
        store.create(
                new GameSession(id, List.of(ZERO, ONE), 0, Game.start(0)),
                clock.instant().plus(properties.grace()),
                null);
    }

    @AfterEach
    void cleanUp() {
        redis.delete(GamePresence.key(id));
        redis.opsForZSet()
                .remove(
                        DeadlineIndex.KEY,
                        DeadlineIndex.absentMember(id, 0),
                        DeadlineIndex.absentMember(id, 1));
    }

    private Double absentScore(int seat) {
        return redis.opsForZSet().score(DeadlineIndex.KEY, DeadlineIndex.absentMember(id, seat));
    }

    @Test
    void 처음_들어오면_입장이고_그_자리의_이탈_마감이_지워진다() {
        assertThat(presence.join(id, ZERO, "a")).isEqualTo(GamePresence.Change.JOINED);

        assertThat(presence.isPresent(id, ZERO)).isTrue();
        assertThat(absentScore(0)).isNull();
        assertThat(absentScore(1)).isNotNull();
    }

    @Test
    void 같은_사람의_두_번째_연결은_변화가_없다() {
        presence.join(id, ZERO, "a");

        assertThat(presence.join(id, ZERO, "b")).isEqualTo(GamePresence.Change.NONE);
    }

    @Test
    void 같은_연결이_두_번_들어와도_한_연결로_센다() {
        presence.join(id, ZERO, "a");
        presence.join(id, ZERO, "a");

        assertThat(presence.leave(id, ZERO, "a")).isEqualTo(GamePresence.Change.LEFT);
        assertThat(presence.isPresent(id, ZERO)).isFalse();
    }

    @Test
    void 다른_연결이_남아_있으면_나가도_이탈이_아니다() {
        presence.join(id, ZERO, "a");
        presence.join(id, ZERO, "b");

        assertThat(presence.leave(id, ZERO, "a")).isEqualTo(GamePresence.Change.NONE);

        assertThat(presence.isPresent(id, ZERO)).isTrue();
        assertThat(absentScore(0)).isNull();
    }

    @Test
    void 마지막_연결이_나가면_이탈이고_이탈_마감이_유예_뒤로_올라간다() {
        presence.join(id, ZERO, "a");
        presence.join(id, ZERO, "b");
        presence.leave(id, ZERO, "a");
        clock.advance(Duration.ofSeconds(3));

        assertThat(presence.leave(id, ZERO, "b")).isEqualTo(GamePresence.Change.LEFT);

        assertThat(presence.isPresent(id, ZERO)).isFalse();
        assertThat(absentScore(0))
                .isEqualTo((double) clock.instant().plus(properties.grace()).toEpochMilli());
    }

    @Test
    void 다시_들어오면_입장이고_이탈_마감이_지워진다() {
        presence.join(id, ZERO, "a");
        presence.leave(id, ZERO, "a");
        assertThat(absentScore(0)).isNotNull();

        assertThat(presence.join(id, ZERO, "c")).isEqualTo(GamePresence.Change.JOINED);

        assertThat(absentScore(0)).isNull();
        assertThat(presence.isPresent(id, ZERO)).isTrue();
    }

    @Test
    void 두_사람의_접속은_서로_영향을_주지_않는다() {
        presence.join(id, ZERO, "a");

        assertThat(presence.isPresent(id, ONE)).isFalse();
        assertThat(presence.connected(id, List.of(ZERO, ONE))).containsExactly(true, false);
        presence.join(id, ONE, "b");
        assertThat(presence.connected(id, List.of(ZERO, ONE))).containsExactly(true, true);
    }

    @Test
    void 연결_기록은_유효_시간이_지나면_접속_중이_아니고_갱신하면_다시_접속_중이다() {
        presence.join(id, ZERO, "a");

        clock.advance(properties.ttl().plusSeconds(1));
        assertThat(presence.isPresent(id, ZERO)).isFalse();

        presence.refresh(id, ZERO, "a");
        assertThat(presence.isPresent(id, ZERO)).isTrue();
        clock.advance(properties.ttl().minusSeconds(1));
        assertThat(presence.isPresent(id, ZERO)).isTrue();
    }

    @Test
    void 유효_시간이_지난_기록_뒤에_들어오면_입장으로_본다() {
        presence.join(id, ZERO, "a");
        clock.advance(properties.ttl().plusSeconds(1));

        assertThat(presence.join(id, ZERO, "b")).isEqualTo(GamePresence.Change.JOINED);
    }

    @Test
    void 접속_기록_키는_진행_중_게임_보관_시간으로_만료된다() {
        presence.join(id, ZERO, "a");

        assertThat(redis.getExpire(GamePresence.key(id)))
                .isPositive()
                .isLessThanOrEqualTo(stateProperties.activeTtl().toSeconds());
    }

    @Test
    void 참가자가_아니면_아무것도_쓰지_않는다() {
        assertThat(presence.join(id, STRANGER, "a")).isEqualTo(GamePresence.Change.NONE);

        assertThat(redis.hasKey(GamePresence.key(id))).isFalse();
        assertThat(presence.isPresent(id, STRANGER)).isFalse();
    }

    @Test
    void 없는_게임에는_아무것도_쓰지_않는다() {
        String missing = UUID.randomUUID().toString();

        assertThat(presence.join(missing, ZERO, "a")).isEqualTo(GamePresence.Change.NONE);
        assertThat(presence.leave(missing, ZERO, "a")).isEqualTo(GamePresence.Change.NONE);

        assertThat(redis.hasKey(GamePresence.key(missing))).isFalse();
    }

    @Test
    void 끝난_게임에는_들어오지도_이탈_마감을_올리지도_않는다() {
        presence.join(id, ZERO, "a");
        String token = lock.acquire(id).orElseThrow();
        Game over = Game.start(0).forfeit(1, GameEvent.GameOver.Reason.IDLE_FORFEIT).game();
        store.saveIfLocked(
                new GameSession(
                        id,
                        List.of(ZERO, ONE),
                        1,
                        over,
                        null,
                        List.of(0, 0),
                        GameEvent.GameOver.Reason.IDLE_FORFEIT),
                token,
                GameLogEntry.start(Instant.now()));
        lock.release(id, token);

        assertThat(presence.join(id, ONE, "b")).isEqualTo(GamePresence.Change.NONE);
        assertThat(presence.leave(id, ZERO, "a")).isEqualTo(GamePresence.Change.NONE);

        assertThat(absentScore(0)).isNull();
        assertThat(absentScore(1)).isNull();
        assertThat(presence.isPresent(id, ONE)).isFalse();
    }
}
