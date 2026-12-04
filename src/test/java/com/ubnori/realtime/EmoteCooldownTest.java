package com.ubnori.realtime;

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

/** 이모티콘 쿨다운을 실제 Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class EmoteCooldownTest {

    @Autowired StringRedisTemplate redis;

    private final String gameId = UUID.randomUUID().toString();

    private EmoteCooldown cooldown(Duration duration) {
        return new EmoteCooldown(redis, new GameEmoteProperties(duration));
    }

    @Test
    void 같은_판의_같은_회원은_쿨다운_안에_다시_보낼_수_없다() {
        EmoteCooldown cooldown = cooldown(Duration.ofSeconds(30));

        assertThat(cooldown.tryAcquire(gameId, 1)).isTrue();
        assertThat(cooldown.tryAcquire(gameId, 1)).isFalse();
    }

    @Test
    void 쿨다운이_지나면_다시_보낼_수_있다() throws Exception {
        EmoteCooldown cooldown = cooldown(Duration.ofMillis(300));
        assertThat(cooldown.tryAcquire(gameId, 1)).isTrue();

        Thread.sleep(500);

        assertThat(cooldown.tryAcquire(gameId, 1)).isTrue();
    }

    @Test
    void 다른_회원과_다른_판은_서로_영향이_없다() {
        EmoteCooldown cooldown = cooldown(Duration.ofSeconds(30));
        String otherGame = UUID.randomUUID().toString();

        assertThat(cooldown.tryAcquire(gameId, 1)).isTrue();
        assertThat(cooldown.tryAcquire(gameId, 2)).isTrue();
        assertThat(cooldown.tryAcquire(otherGame, 1)).isTrue();
    }

    @Test
    void 쿨다운_키에는_만료_시간이_있어_쌓이지_않는다() {
        cooldown(Duration.ofSeconds(30)).tryAcquire(gameId, 7);

        assertThat(redis.getExpire(EmoteCooldown.key(gameId, 7), TimeUnit.MILLISECONDS))
                .isBetween(20_000L, 30_000L);
    }
}
