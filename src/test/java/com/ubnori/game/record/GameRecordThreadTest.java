package com.ubnori.game.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.FinishedGames;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 저장기를 실제 예약 실행으로 돌려, DB가 멈춰도 턴 타이머가 도는 공용 스레드가 막히지 않는지 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "ubnori.game.record.scan-interval=100ms")
@DirtiesContext
class GameRecordThreadTest {

    @Autowired GameSessionService service;
    @Autowired GameRecordRepository games;
    @Autowired UniversityRepository universities;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    @Autowired
    @Qualifier("taskScheduler")
    ThreadPoolTaskScheduler shared;

    @MockitoSpyBean GameRecorder recorder;

    private final CountDownLatch release = new CountDownLatch(1);
    private RecordFixtures fixtures;

    @AfterEach
    void cleanUp() {
        release.countDown();
        fixtures.cleanUp();
    }

    @Test
    void 저장이_멈춰도_공용_예약_스레드는_일한다() throws Exception {
        fixtures = new RecordFixtures(universities, users, jdbc, redis);
        List<Long> players =
                List.of(fixtures.member("영", null).getId(), fixtures.member("일", null).getId());
        CountDownLatch entered = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        doAnswer(
                        invocation -> {
                            thread.set(Thread.currentThread().getName());
                            entered.countDown();
                            release.await(30, TimeUnit.SECONDS);
                            return invocation.callRealMethod();
                        })
                .when(recorder)
                .save(any(FinishedGame.class));
        String id = service.create(players, 0).gameId();
        service.runAbsence(id, 0, Instant.now().plus(Duration.ofHours(1))).orElseThrow();
        redis.opsForZSet().add(FinishedGames.KEY, id, 0);

        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(thread.get()).startsWith("game-record-");
        shared.submit(() -> {}).get(2, TimeUnit.SECONDS);
        String other = service.create(players, 0).gameId();
        assertThat(service.throwSticks(other, players.get(0), 0).session().seq()).isEqualTo(1);

        release.countDown();
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!games.existsByGameKey(id) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(games.existsByGameKey(id)).isTrue();
    }
}
