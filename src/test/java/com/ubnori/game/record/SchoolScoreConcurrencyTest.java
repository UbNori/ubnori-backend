package com.ubnori.game.record;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameMode;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Instant;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** 두 학교의 판들을 동시에 저장해도 교착 없이 합계가 맞는다(설정은 기본 상한). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SchoolScoreConcurrencyTest {

    private static final int ROUNDS = 10;
    private static final int PER_ROUND = 4;
    private static final Instant AT = Instant.parse("2026-12-08T01:00:00Z");

    @Autowired GameRecorder recorder;
    @Autowired UniversityRepository universities;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private RecordFixtures fixtures;
    private University schoolA;
    private University schoolB;
    private final List<User> aUsers = new ArrayList<>();
    private final List<User> bUsers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        fixtures = new RecordFixtures(universities, users, jdbc, redis);
        schoolA = fixtures.school("가대");
        schoolB = fixtures.school("나대");
        // 판마다 사람이 다르다. 같은 사람이 끼면 회원 잠금에서 이미 한 줄로 서므로 학교 행의 잠금 순서를 확인할 수 없다.
        for (int i = 0; i < PER_ROUND; i += 1) {
            aUsers.add(fixtures.member("가", schoolA));
            bUsers.add(fixtures.member("나", schoolB));
        }
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    @Test
    void 학교_행을_잡는_순서가_판마다_반대여도_교착_없이_합계가_맞는다() throws Exception {
        int rounds = ROUNDS;
        int perRound = PER_ROUND;
        List<GameLogEntry> log = List.of(Games.start(AT), Games.thrown(1, AT));
        try (ExecutorService pool = Executors.newFixedThreadPool(perRound)) {
            for (int round = 0; round < rounds; round += 1) {
                CyclicBarrier barrier = new CyclicBarrier(perRound);
                List<Future<?>> saving = new ArrayList<>();
                for (int i = 0; i < perRound; i += 1) {
                    // 절반은 (가, 나), 나머지는 (나, 가) 순서의 판이다. 이긴 쪽(자리 1)도 판마다 갈린다.
                    long a = aUsers.get(i).getId();
                    long b = bUsers.get(i).getId();
                    List<Long> ids = i % 2 == 0 ? List.of(a, b) : List.of(b, a);
                    FinishedGame finished = Games.completed(ids, GameMode.QUICK, log);
                    saving.add(
                            pool.submit(
                                    () -> {
                                        barrier.await(5, TimeUnit.SECONDS);
                                        recorder.save(finished);
                                        return null;
                                    }));
                }
                for (Future<?> one : saving) {
                    one.get(30, TimeUnit.SECONDS); // 교착이면 여기서 예외
                }
            }
        }

        int games = rounds * perRound;
        for (University school : List.of(schoolA, schoolB)) {
            for (String kind : List.of("WEEK", "SEASON")) {
                int total =
                        jdbc.queryForObject(
                                "SELECT SUM(wins + losses) FROM university_score"
                                        + " WHERE university_id = ? AND period_kind = ?",
                                Integer.class,
                                school.getId(),
                                kind);
                assertThat(total).as("%s %s", school.getShortName(), kind).isEqualTo(games);
            }
        }
        // 한 판에 한 학교가 이기고 한 학교가 진다.
        int wins =
                jdbc.queryForObject(
                        "SELECT SUM(wins) FROM university_score WHERE period_kind = 'SEASON'"
                                + " AND university_id IN (?, ?)",
                        Integer.class,
                        schoolA.getId(),
                        schoolB.getId());
        assertThat(wins).isEqualTo(games);
    }
}
