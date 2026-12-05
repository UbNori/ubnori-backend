package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.MascotRepository;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Clock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** 검사기가 줄의 짝을 지어 판을 만드는지 실제 DB·Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class MatchScannerTest {

    @Autowired MatchScanner scanner;
    @Autowired MatchQueue queue;
    @Autowired com.ubnori.game.state.ActiveGames activeGames;
    @Autowired UserRepository users;
    @Autowired MascotRepository mascots;
    @Autowired UniversityRepository universities;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired Clock clock;

    private MatchFixtures fixtures;
    private String gameId;

    @BeforeEach
    void setUp() {
        redis.delete(redis.keys("match:*"));
        fixtures = new MatchFixtures(universities, mascots, users, jdbc);
    }

    @AfterEach
    void tearDown() {
        if (gameId != null) {
            redis.delete("game:{" + gameId + "}:state");
            redis.opsForZSet()
                    .remove(
                            "game:deadlines",
                            "TURN:" + gameId,
                            "ABSENT:" + gameId + ":0",
                            "ABSENT:" + gameId + ":1");
        }
        var keys = redis.keys("match:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
        fixtures.cleanUp();
    }

    @Test
    void 줄의_짝을_지어_판을_만들고_개수를_돌려준다_줄이_비면_0() {
        University school1 = fixtures.school("라대", false);
        University school2 = fixtures.school("마대", false);
        User a = fixtures.member("a", school1, 1000);
        User b = fixtures.member("b", school2, 1000);
        queue.enqueue(new Waiter(a.getId(), school1.getId(), 1000, clock.instant()));
        queue.enqueue(new Waiter(b.getId(), school2.getId(), 1000, clock.instant()));

        assertThat(scanner.scanOnce()).isEqualTo(1);
        gameId = activeGames.find(a.getId()).orElseThrow();

        assertThat(activeGames.find(b.getId())).contains(gameId);
        assertThat(scanner.scanOnce()).isZero();
    }
}
