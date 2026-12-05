package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 회원 → 판 대응을 실제 Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ActiveGamesTest {

    private static final long A = 910_001L;
    private static final long B = 910_002L;

    @Autowired ActiveGames activeGames;
    @Autowired GameStateStore store;
    @Autowired GameStateProperties properties;
    @Autowired StringRedisTemplate redis;

    private final String id = UUID.randomUUID().toString();

    @AfterEach
    void cleanUp() {
        redis.delete(List.of(ActiveGames.key(A), ActiveGames.key(B), GameStateStore.key(id)));
        redis.opsForZSet()
                .remove(
                        DeadlineIndex.KEY,
                        DeadlineIndex.turnMember(id),
                        DeadlineIndex.absentMember(id, 0),
                        DeadlineIndex.absentMember(id, 1));
    }

    private void createGame(boolean over) {
        Game game =
                over
                        ? Game.start(0).forfeit(1, GameEvent.GameOver.Reason.IDLE_FORFEIT).game()
                        : Game.start(0);
        store.create(
                new GameSession(
                        id,
                        List.of(A, B),
                        0,
                        game,
                        null,
                        List.of(0, 0),
                        over ? GameEvent.GameOver.Reason.IDLE_FORFEIT : null));
    }

    @Test
    void 쓴_뒤에는_두_회원_모두_판_번호를_찾는다() {
        createGame(false);

        activeGames.set(id, List.of(A, B));

        assertThat(activeGames.find(A)).contains(id);
        assertThat(activeGames.find(B)).contains(id);
    }

    @Test
    void 키가_없으면_비어_있다() {
        assertThat(activeGames.find(A)).isEmpty();
    }

    @Test
    void 판이_끝났으면_비어_있고_키가_지워진다() {
        createGame(true);
        activeGames.set(id, List.of(A, B));

        assertThat(activeGames.find(A)).isEmpty();
        assertThat(redis.hasKey(ActiveGames.key(A))).isFalse();
    }

    @Test
    void 판_상태가_사라졌으면_비어_있고_키가_지워진다() {
        activeGames.set(id, List.of(A, B));

        assertThat(activeGames.find(B)).isEmpty();
        assertThat(redis.hasKey(ActiveGames.key(B))).isFalse();
    }

    @Test
    void 키의_유효_시간은_진행_중_보관_시간_이하다() {
        createGame(false);
        activeGames.set(id, List.of(A, B));

        Long ttl = redis.getExpire(ActiveGames.key(A), java.util.concurrent.TimeUnit.MILLISECONDS);

        assertThat(ttl).isPositive().isLessThanOrEqualTo(properties.activeTtl().toMillis());
        assertThat(Duration.ofMillis(ttl)).isGreaterThan(Duration.ofMinutes(1));
    }
}
