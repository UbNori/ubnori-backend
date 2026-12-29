package com.ubnori.auth.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.time.Duration;
import java.time.Instant;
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
    void 읽기만_하면_토큰이_남는다() {
        String token = store.issue(42L);

        assertThat(store.findSession(token).orElseThrow().userId()).isEqualTo(42L);
        assertThat(store.consume(token)).contains(42L);
        assertThat(store.findSession(token)).isEmpty();
        assertThat(store.findSession(null)).isEmpty();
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

    // ---- 2단계 인증 시각 ----

    @Test
    void 인증_시각을_함께_저장하고_꺼내면_그대로_돌려준다() {
        Instant verifiedAt = Instant.ofEpochSecond(1_800_000_000L);
        String token = store.issue(42L, verifiedAt);

        var session = store.consumeSession(token);

        assertThat(session).isPresent();
        assertThat(session.get().userId()).isEqualTo(42L);
        assertThat(session.get().mfaVerifiedAt()).isEqualTo(verifiedAt);
        assertThat(store.consumeSession(token)).isEmpty();
    }

    @Test
    void 인증_시각이_없으면_null이고_이전_방식으로_꺼내도_회원_번호가_나온다() {
        assertThat(store.consumeSession(store.issue(42L)).orElseThrow().mfaVerifiedAt()).isNull();

        String token = store.issue(42L, Instant.ofEpochSecond(1_800_000_000L));
        assertThat(store.consume(token)).contains(42L);
    }

    @Test
    void 이전_형식으로_저장된_값도_읽는다() {
        // 이 기능이 생기기 전에 발급되어 Redis에 남아 있는 토큰(값이 회원 번호뿐)도 그대로 쓸 수 있어야 한다.
        Set<String> before = new HashSet<>(refreshKeys());
        String token = store.issue(42L, Instant.ofEpochSecond(1_800_000_000L));
        Set<String> added = new HashSet<>(refreshKeys());
        added.removeAll(before);
        redis.opsForValue().set(added.iterator().next(), "42", Duration.ofMinutes(1));

        var session = store.consumeSession(token).orElseThrow();

        assertThat(session.userId()).isEqualTo(42L);
        assertThat(session.mfaVerifiedAt()).isNull();
    }

    @Test
    void 저장된_값의_형식이_망가졌으면_쓸_수_없는_토큰으로_본다() {
        // 해시 키를 알 수 없으므로 발급한 토큰의 키를 찾아 값을 망가뜨린다.
        Set<String> before = new HashSet<>(refreshKeys());
        String token = store.issue(42L, Instant.ofEpochSecond(1_800_000_000L));
        Set<String> added = new HashSet<>(refreshKeys());
        added.removeAll(before);
        redis.opsForValue().set(added.iterator().next(), "42:not-a-number", Duration.ofMinutes(1));

        assertThat(store.consumeSession(token)).isEmpty();
    }
}
