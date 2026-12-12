package com.ubnori.moderation;

import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.record.GamePlayerRecordRepository;
import com.ubnori.game.record.GameRecordRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** 같은 신고를 한꺼번에 눌러도 하나만 저장되는지. 요청마다 커밋해야 해서 트랜잭션 없이 돌리고 끝나면 지운다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ReportConcurrencyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired GameRecordRepository games;
    @Autowired GamePlayerRecordRepository players;

    private final List<Long> userIds = new ArrayList<>();
    private String gameId;

    @AfterEach
    void cleanUp() {
        userIds.forEach(id -> jdbc.update("DELETE FROM report WHERE reporter_id = ?", id));
        if (gameId != null) {
            jdbc.update(
                    "DELETE p FROM game_player p JOIN game g ON g.id = p.game_id WHERE g.game_key = ?",
                    gameId);
            jdbc.update("DELETE FROM game WHERE game_key = ?", gameId);
        }
        userIds.forEach(id -> jdbc.update("DELETE FROM user_consent WHERE user_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM users WHERE id = ?", id));
    }

    private Member active(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        userIds.add(member.id());
        jdbc.update("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());
        return member;
    }

    @Test
    void 같은_신고를_동시에_여덟_번_눌러도_하나만_저장된다() throws Exception {
        Member me = active("동시신고");
        Member other = active("동시상대");
        gameId = ReportedGames.finished(games, players, me.id(), other.id());
        String body = "{\"gameId\":\"%s\",\"reason\":\"CHEATING\"}".formatted(gameId);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return mvc.perform(
                                                post("/api/reports")
                                                        .header(
                                                                HttpHeaders.AUTHORIZATION,
                                                                "Bearer " + me.accessToken())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(body))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(7);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM report WHERE reporter_id = ?",
                                Integer.class,
                                me.id()))
                .isEqualTo(1);
    }
}
