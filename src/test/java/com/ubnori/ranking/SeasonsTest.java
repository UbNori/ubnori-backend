package com.ubnori.ranking;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 시즌 행은 트랜잭션 밖에서 동시에 만들어지므로 실제 커밋이 일어나게 트랜잭션 없이 돌린다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SeasonsTest {

    private static final LocalDateTime IN_Q4 = LocalDateTime.parse("2026-12-08T10:00:00");

    @Autowired Seasons seasons;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM season");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM season");
    }

    @Test
    void 시즌이_없으면_그_분기를_만들고_다시_부르면_같은_시즌이다() {
        Season created = seasons.at(IN_Q4);

        assertThat(created.getName()).isEqualTo("2026-Q4");
        assertThat(created.getStartsAt()).isEqualTo(LocalDateTime.parse("2026-10-01T00:00:00"));
        assertThat(created.getEndsAt()).isEqualTo(LocalDateTime.parse("2027-01-01T00:00:00"));
        assertThat(seasons.at(IN_Q4.plusDays(10)).getId()).isEqualTo(created.getId());
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void 찾기만_하면_시즌을_만들지_않는다() {
        assertThat(seasons.find(IN_Q4)).isEmpty();
        assertThat(count()).isZero();

        Season created = seasons.at(IN_Q4);

        assertThat(seasons.find(IN_Q4)).get().extracting(Season::getId).isEqualTo(created.getId());
    }

    @Test
    void 분기_경계에서_시즌이_갈린다() {
        Season q4 = seasons.at(LocalDateTime.parse("2026-12-31T23:59:59.999"));
        Season q1 = seasons.at(LocalDateTime.parse("2027-01-01T00:00:00"));

        assertThat(q4.getName()).isEqualTo("2026-Q4");
        assertThat(q1.getName()).isEqualTo("2027-Q1");
        assertThat(q1.getId()).isNotEqualTo(q4.getId());
        assertThat(seasons.at(LocalDateTime.parse("2026-10-01T00:00:00")).getId())
                .isEqualTo(q4.getId());
    }

    @Test
    void 처음_만드는_저장이_동시에_들어와도_시즌_행은_하나다() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CyclicBarrier start = new CyclicBarrier(threads);
        try {
            List<Future<Long>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(
                        pool.submit(
                                () -> {
                                    start.await(10, TimeUnit.SECONDS);
                                    return seasons.at(IN_Q4).getId();
                                }));
            }
            List<Long> ids = new ArrayList<>();
            for (Future<Long> result : results) {
                ids.add(result.get(30, TimeUnit.SECONDS));
            }
            assertThat(ids).hasSize(threads).containsOnly(ids.get(0));
            assertThat(count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 트랜잭션이_이미_읽은_뒤에_다른_곳이_만든_시즌도_본다() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Long seen =
                    tx.execute(
                            status -> {
                                // 이 트랜잭션의 읽기 시점이 정해진다. 그 뒤에 다른 트랜잭션이 시즌을 만들어 커밋한다.
                                jdbc.queryForObject("SELECT COUNT(*) FROM season", Long.class);
                                try {
                                    other.submit(() -> seasons.at(IN_Q4)).get(30, TimeUnit.SECONDS);
                                } catch (Exception e) {
                                    throw new IllegalStateException(e);
                                }
                                return seasons.at(IN_Q4).getId();
                            });

            assertThat(seen).isEqualTo(seasons.find(IN_Q4).orElseThrow().getId());
            assertThat(count()).isEqualTo(1);
        } finally {
            other.shutdownNow();
        }
    }

    private long count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM season", Long.class);
    }
}
