package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 매칭 줄을 실제 Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class MatchQueueTest {

    private static final Instant T0 = Instant.parse("2026-12-05T00:00:00Z");

    @Autowired MatchQueue queue;
    @Autowired MatchProperties properties;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    @AfterEach
    void clean() {
        var keys = redis.keys("match:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    private static Waiter w(long id, int mmr, long sinceSeconds) {
        return new Waiter(id, 1, mmr, T0.plusSeconds(sinceSeconds));
    }

    @Test
    void 두_번_서도_한_항목이고_두_번째는_처음의_since를_돌려준다() {
        Waiter first = queue.enqueue(w(1, 1000, 0)).orElseThrow();
        Waiter second = queue.enqueue(w(1, 1000, 50)).orElseThrow();

        assertThat(first.since()).isEqualTo(T0);
        assertThat(second.since()).isEqualTo(T0);
        assertThat(queue.waiters(10)).hasSize(1);
    }

    @Test
    void 다시_서면_유효_시간이_다시_채워진다() {
        queue.enqueue(w(1, 1000, 0));
        redis.expire(MatchQueue.entryKey(1), java.time.Duration.ofSeconds(2));

        queue.enqueue(w(1, 1000, 0));

        assertThat(redis.getExpire(MatchQueue.entryKey(1), TimeUnit.MILLISECONDS))
                .isGreaterThan(5_000);
    }

    @Test
    void leave는_있었으면_true_없었으면_false() {
        queue.enqueue(w(1, 1000, 0));

        assertThat(queue.leave(1)).isTrue();
        assertThat(queue.leave(1)).isFalse();
        assertThat(queue.find(1)).isEmpty();
    }

    @Test
    void 항목이_만료되면_목록이_그_멤버를_건너뛰고_정렬_집합에서도_지운다() {
        queue.enqueue(w(1, 1000, 0));
        queue.enqueue(w(2, 1000, 1));
        redis.delete(MatchQueue.entryKey(1));

        assertThat(queue.waiters(10)).extracting(Waiter::userId).containsExactly(2L);
        assertThat(redis.opsForZSet().score(MatchQueue.QUEUE, "1")).isNull();
    }

    @Test
    void refresh는_지워진_항목을_되살리지_않는다() {
        queue.enqueue(w(1, 1000, 0));
        queue.leave(1);

        assertThat(queue.refresh(1)).isFalse();
        assertThat(queue.find(1)).isEmpty();
        assertThat(redis.hasKey(MatchQueue.entryKey(1))).isFalse();
    }

    @Test
    void refresh는_있는_항목의_유효_시간을_다시_채운다() {
        queue.enqueue(w(1, 1000, 0));
        redis.expire(MatchQueue.entryKey(1), java.time.Duration.ofSeconds(2));

        assertThat(queue.refresh(1)).isTrue();

        assertThat(redis.getExpire(MatchQueue.entryKey(1), TimeUnit.MILLISECONDS))
                .isGreaterThan(5_000)
                .isLessThanOrEqualTo(properties.queueTtl().toMillis());
    }

    @Test
    void waiters는_오래_기다린_순_같으면_회원_번호_순이고_limit에서_자른다() {
        queue.enqueue(w(3, 1000, 5));
        queue.enqueue(w(2, 1200, 5));
        queue.enqueue(w(1, 1100, 9));
        queue.enqueue(w(4, 900, 1));

        assertThat(queue.waiters(10)).extracting(Waiter::userId).containsExactly(4L, 2L, 3L, 1L);
        assertThat(queue.waiters(2)).extracting(Waiter::userId).containsExactly(4L, 2L);
    }

    @Test
    void claim은_둘_다_있으면_성공하고_둘_다_줄에서_사라진다() {
        queue.enqueue(w(1, 1000, 0));
        queue.enqueue(w(2, 1000, 0));

        assertThat(queue.claim(1, 2)).isTrue();

        assertThat(queue.find(1)).isEmpty();
        assertThat(queue.find(2)).isEmpty();
        assertThat(queue.waiters(10)).isEmpty();
        assertThat(redis.opsForZSet().zCard(MatchQueue.QUEUE)).isZero();
    }

    @Test
    void claim은_한_명이라도_없으면_실패하고_남은_사람은_그대로다() {
        queue.enqueue(w(1, 1000, 0));

        assertThat(queue.claim(1, 2)).isFalse();

        assertThat(queue.find(1)).isPresent();
        assertThat(queue.waiters(10)).extracting(Waiter::userId).containsExactly(1L);
    }

    @Test
    void 같은_둘을_동시에_claim해도_성공은_하나() throws Exception {
        queue.enqueue(w(1, 1000, 0));
        queue.enqueue(w(2, 1000, 0));

        assertThat(raceClaims(8, 1, 2)).isEqualTo(1);
    }

    @Test
    void 한_사람을_공유하는_두_짝은_하나만_성공한다() throws Exception {
        queue.enqueue(w(1, 1000, 0));
        queue.enqueue(w(2, 1000, 0));
        queue.enqueue(w(3, 1000, 0));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        results.add(
                pool.submit(
                        () -> {
                            go.await();
                            return queue.claim(1, 2);
                        }));
        results.add(
                pool.submit(
                        () -> {
                            go.await();
                            return queue.claim(2, 3);
                        }));
        go.countDown();
        int wins = 0;
        for (Future<Boolean> f : results) {
            if (f.get(10, TimeUnit.SECONDS)) {
                wins++;
            }
        }
        pool.shutdownNow();

        assertThat(wins).isEqualTo(1);
    }

    @Test
    void restore한_항목은_원래_since로_읽힌다() {
        queue.enqueue(w(1, 1000, 0));
        Waiter original = queue.find(1).orElseThrow();
        queue.leave(1);

        queue.restore(original);

        assertThat(queue.find(1)).contains(original);
    }

    @Test
    void 판_기록이_있는_회원은_줄에_설_수_없다() {
        redis.opsForValue().set(com.ubnori.game.state.ActiveGames.key(1), "some-game");

        assertThat(queue.enqueue(w(1, 1000, 0))).isEmpty();

        assertThat(queue.find(1)).isEmpty();
        assertThat(redis.opsForZSet().zCard(MatchQueue.QUEUE)).isZero();
        redis.delete(com.ubnori.game.state.ActiveGames.key(1));
    }

    @Test
    void claim이_성공하면_표식이_남아_표식이_있는_동안_서지_못한다() {
        queue.enqueue(w(1, 1000, 0));
        queue.enqueue(w(2, 1000, 0));

        assertThat(queue.claim(1, 2)).isTrue();

        assertThat(queue.isPending(1)).isTrue();
        assertThat(queue.isPending(2)).isTrue();
        assertThat(queue.enqueue(w(1, 1000, 0))).isEmpty();

        queue.clearPending(1, 2);

        assertThat(queue.isPending(1)).isFalse();
        assertThat(queue.enqueue(w(1, 1000, 0))).isPresent();
    }

    @Test
    void claim이_실패하면_표식을_남기지_않는다() {
        queue.enqueue(w(1, 1000, 0));

        assertThat(queue.claim(1, 2)).isFalse();

        assertThat(queue.isPending(1)).isFalse();
        assertThat(queue.isPending(2)).isFalse();
    }

    private int raceClaims(int threads, long a, long b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(
                    pool.submit(
                            () -> {
                                go.await();
                                return queue.claim(a, b);
                            }));
        }
        go.countDown();
        int wins = 0;
        for (Future<Boolean> f : results) {
            if (f.get(10, TimeUnit.SECONDS)) {
                wins++;
            }
        }
        pool.shutdownNow();
        return wins;
    }
}
