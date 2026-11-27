package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 게임 잠금을 실제 Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameLockTest {

    @Autowired StringRedisTemplate redis;

    private final String gameId = UUID.randomUUID().toString();

    private GameLock lock(Duration ttl, Duration wait) {
        return new GameLock(
                redis,
                new GameStateProperties(Duration.ofHours(1), Duration.ofMinutes(1), ttl, wait));
    }

    @Test
    void 한_게임은_한_번에_한_곳만_잠근다() {
        GameLock lock = lock(Duration.ofSeconds(5), Duration.ZERO);

        assertThat(lock.acquire(gameId)).isPresent();
        assertThat(lock.acquire(gameId)).isEmpty();
        assertThat(lock.acquire(UUID.randomUUID().toString())).isPresent();
    }

    @Test
    void 잠금에는_만료_시간이_있다() {
        lock(Duration.ofSeconds(5), Duration.ZERO).acquire(gameId);

        assertThat(redis.getExpire(GameLock.key(gameId), TimeUnit.MILLISECONDS))
                .isBetween(3_000L, 5_000L);
    }

    @Test
    void 자기_토큰으로만_풀_수_있다() {
        GameLock lock = lock(Duration.ofSeconds(5), Duration.ZERO);
        String token = lock.acquire(gameId).orElseThrow();

        lock.release(gameId, "남의 토큰");
        assertThat(lock.acquire(gameId)).isEmpty();

        lock.release(gameId, token);
        assertThat(lock.acquire(gameId)).isPresent();
    }

    @Test
    void 기다리는_동안_잠금이_풀리면_이어서_잠근다() {
        GameLock lock = lock(Duration.ofMillis(200), Duration.ofSeconds(5));
        String first = lock.acquire(gameId).orElseThrow();

        // 첫 잠금은 풀지 않고 만료되기를 기다린다.
        assertThat(lock.acquire(gameId)).hasValueSatisfying(t -> assertThat(t).isNotEqualTo(first));
    }
}
