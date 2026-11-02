package com.ubnori.auth.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RefreshTokenStoreTest {

    @Autowired RefreshTokenStore store;
    @Autowired StringRedisTemplate redis;
    @Autowired JwtProperties properties;

    private Set<String> refreshKeys() {
        Set<String> keys = redis.keys("refresh:*");
        return keys == null ? Set.of() : keys;
    }

    @Test
    void 발급한_토큰은_한_번만_쓸_수_있다() {
        String token = store.issue(42L);

        assertThat(store.consume(token)).contains(42L);
        assertThat(store.consume(token)).isEmpty();
    }

    @Test
    void 토큰마다_다른_무작위_값이다() {
        assertThat(store.issue(1L)).isNotEqualTo(store.issue(1L)).hasSizeGreaterThanOrEqualTo(43);
    }

    @Test
    void Redis에는_토큰_원문이_아니라_해시만_저장되고_만료시간이_걸린다() {
        Set<String> before = new HashSet<>(refreshKeys());

        String token = store.issue(42L);

        Set<String> added = new HashSet<>(refreshKeys());
        added.removeAll(before);
        assertThat(added).hasSize(1);
        String key = added.iterator().next();
        assertThat(key).doesNotContain(token).matches("refresh:[0-9a-f]{64}");
        assertThat(redis.opsForValue().get(key)).isEqualTo("42");
        Long ttl = redis.getExpire(key);
        assertThat(ttl).isPositive().isLessThanOrEqualTo(properties.refreshTokenTtl().toSeconds());
        assertThat(Duration.ofSeconds(ttl))
                .isGreaterThan(properties.refreshTokenTtl().minusMinutes(1));
    }

    @Test
    void 폐기한_토큰은_쓸_수_없다() {
        String token = store.issue(42L);

        store.revoke(token);

        assertThat(store.consume(token)).isEmpty();
    }

    @Test
    void 없는_토큰이나_빈_값은_조용히_실패한다() {
        assertThat(store.consume("never-issued-token")).isEmpty();
        assertThat(store.consume("")).isEmpty();
        assertThat(store.consume("   ")).isEmpty();
        assertThat(store.consume(null)).isEmpty();
        store.revoke("never-issued-token");
        store.revoke(null);
    }

    @Test
    void 같은_토큰으로_동시에_요청해도_한_번만_성공한다() throws Exception {
        String token = store.issue(42L);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(
                        pool.submit(
                                () -> {
                                    ready.countDown();
                                    go.await();
                                    Optional<Long> result = store.consume(token);
                                    if (result.isPresent()) {
                                        successes.incrementAndGet();
                                    }
                                    return null;
                                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes.get()).isEqualTo(1);
    }
}
