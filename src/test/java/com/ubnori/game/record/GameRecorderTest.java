package com.ubnori.game.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameMode;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Instant;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameRecorderTest {

    private static final Instant T0 = Instant.parse("2026-12-08T01:00:00Z");
    private static final Instant T1 = T0.plusSeconds(3);
    private static final Instant T2 = T0.plusMillis(7_250);

    @Autowired GameRecorder recorder;
    @Autowired GameRecordRepository games;
    @Autowired GamePlayerRecordRepository players;
    @Autowired GameMoveRecordRepository moves;
    @Autowired UniversityRepository universities;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private RecordFixtures fixtures;
    private University school;
    private User zero;
    private User one;

    @BeforeEach
    void setUp() {
        fixtures = new RecordFixtures(universities, users, jdbc, redis);
        school = fixtures.school("가대");
        zero = fixtures.member("영", school);
        one = fixtures.member("일", fixtures.school("나대"));
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    @Test
    void 판과_두_사람과_수를_저장한다() {
        FinishedGame finished =
                game(List.of(Games.start(T0), Games.thrown(1, T1), Games.moved(2, T2)));

        recorder.save(finished);

        GameRecord game = games.findByGameKey(finished.session().gameId()).orElseThrow();
        assertThat(game.getMode()).isEqualTo(GameMode.FRIENDLY);
        assertThat(game.getEndReason()).isEqualTo(GameEvent.GameOver.Reason.COMPLETED);
        assertThat(game.getWinnerUserId()).isEqualTo(one.getId());
        // DB의 시각은 서울 시각이다.
        assertThat(game.getStartedAt()).isEqualTo(LocalDateTime.parse("2026-12-08T10:00:00"));
        assertThat(game.getEndedAt()).isEqualTo(LocalDateTime.parse("2026-12-08T10:00:07.250"));

        List<GamePlayerRecord> saved = players.findByGameIdInOrderBySeat(List.of(game.getId()));
        assertThat(saved).extracting(GamePlayerRecord::getSeat).containsExactly(0, 1);
        assertThat(saved)
                .extracting(GamePlayerRecord::getUserId)
                .containsExactly(zero.getId(), one.getId());
        assertThat(saved.get(0).getUniversityId()).isEqualTo(school.getId());
        assertThat(saved).extracting(GamePlayerRecord::getFinishedPieces).containsExactly(1, 4);
        assertThat(saved)
                .extracting(GamePlayerRecord::getResult)
                .containsExactly(GameResult.LOSE, GameResult.WIN);

        List<GameMoveRecord> log = moves.findByGameIdOrderBySeq(game.getId());
        assertThat(log).extracting(GameMoveRecord::getSeq).containsExactly(1L, 2L);
        GameMoveRecord thrown = log.get(0);
        assertThat(thrown.getType()).isEqualTo(GameLogEntry.Kind.THROW);
        assertThat(thrown.getThrowResult()).isEqualTo(YutResult.MO);
        assertThat(thrown.getPieceIds()).isEmpty();
        assertThat(thrown.getFromNode()).isNull();
        assertThat(thrown.isAuto()).isFalse();
        GameMoveRecord moved = log.get(1);
        assertThat(moved.getType()).isEqualTo(GameLogEntry.Kind.MOVE);
        assertThat(moved.getSeat()).isEqualTo(1);
        assertThat(moved.getPieceIds()).containsExactly(0, 2);
        assertThat(moved.getFromNode()).isZero();
        assertThat(moved.getToNode()).isEqualTo(5);
        assertThat(moved.isFinished()).isFalse();
        assertThat(moved.getCapturedPieceIds()).containsExactly(1);
        assertThat(moved.isAuto()).isTrue();
        assertThat(moved.getCreatedAt()).isEqualTo(LocalDateTime.parse("2026-12-08T10:00:07.250"));
    }

    @Test
    void 학교가_없는_회원은_학교를_비운다() {
        User none = fixtures.member("무", null);
        FinishedGame finished =
                Games.completed(List.of(none.getId(), one.getId()), List.of(Games.start(T0)));

        recorder.save(finished);

        Long id = games.findByGameKey(finished.session().gameId()).orElseThrow().getId();
        assertThat(players.findByGameIdInOrderBySeat(List.of(id)).get(0).getUniversityId())
                .isNull();
    }

    @Test
    void 시작_항목이_없으면_시작_시각에_끝난_시각을_쓴다() {
        FinishedGame finished = game(List.of(Games.moved(7, T1), Games.forfeit(8, T2)));

        recorder.save(finished);

        GameRecord game = games.findByGameKey(finished.session().gameId()).orElseThrow();
        assertThat(game.getStartedAt()).isEqualTo(game.getEndedAt());
        assertThat(moves.findByGameIdOrderBySeq(game.getId()))
                .extracting(GameMoveRecord::getSeq)
                .containsExactly(7L);
    }

    @Test
    void 같은_판을_두_번_저장하면_실패하고_한_벌만_남는다() {
        FinishedGame finished = game(List.of(Games.start(T0), Games.thrown(1, T1)));
        recorder.save(finished);

        assertThatThrownBy(() -> recorder.save(finished))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(games.existsByGameKey(finished.session().gameId())).isTrue();
        assertThat(count("game")).isEqualTo(1);
        assertThat(count("game_player")).isEqualTo(2);
        assertThat(count("game_move")).isEqualTo(1);
    }

    @Test
    void 중간에_실패하면_아무것도_남지_않는다() {
        FinishedGame broken = game(List.of(Games.thrown(1, T1), Games.thrown(1, T2)));

        assertThatThrownBy(() -> recorder.save(broken))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(count("game")).isZero();
        assertThat(count("game_player")).isZero();
        assertThat(count("game_move")).isZero();
    }

    @Test
    void 빠른_대전은_두_사람의_점수와_판_수를_바꾸고_증감을_남긴다() {
        FinishedGame finished = quick(manual());

        recorder.save(finished);

        assertRating(zero, 984, 1);
        assertRating(one, 1016, 1);
        assertThat(deltas(finished)).containsExactly(-16, 16);
    }

    @Test
    void 저장하는_시점의_점수로_계산한다() {
        jdbc.update("UPDATE users SET mmr = 1200 WHERE id = ?", zero.getId());

        recorder.save(quick(manual()));

        assertRating(zero, 1176, 1);
        assertRating(one, 1024, 1);
    }

    @Test
    void 친선전은_점수를_바꾸지_않는다() {
        FinishedGame finished = game(manual());

        recorder.save(finished);

        assertRating(zero, 1000, 0);
        assertRating(one, 1000, 0);
        assertThat(deltas(finished)).containsExactly(null, null);
    }

    @Test
    void 사람이_직접_둔_수가_없으면_점수를_바꾸지_않는다() {
        FinishedGame finished =
                quick(
                        List.of(
                                Games.start(T0),
                                Games.autoThrown(1, T1),
                                Games.moved(2, T2),
                                Games.forfeit(3, T2)));

        recorder.save(finished);

        assertRating(zero, 1000, 0);
        assertRating(one, 1000, 0);
        assertThat(deltas(finished)).containsExactly(null, null);
    }

    @Test
    void 같은_판을_다시_저장해도_한_번만_반영한다() {
        FinishedGame finished = quick(manual());
        recorder.save(finished);

        assertThatThrownBy(() -> recorder.save(finished))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertRating(zero, 984, 1);
        assertRating(one, 1016, 1);
    }

    @Test
    void 중간에_실패하면_점수도_그대로다() {
        FinishedGame broken = quick(List.of(Games.thrown(1, T1), Games.thrown(1, T2)));

        assertThatThrownBy(() -> recorder.save(broken))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertRating(zero, 1000, 0);
        assertRating(one, 1000, 0);
    }

    @Test
    void 정지된_회원의_판도_반영한다() {
        jdbc.update("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", zero.getId());

        recorder.save(quick(manual()));

        assertRating(zero, 984, 1);
    }

    @Test
    void 한_사람이_낀_두_판을_동시에_저장해도_둘_다_반영된다() throws Exception {
        int rounds = 20;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < rounds; i += 1) {
                CyclicBarrier barrier = new CyclicBarrier(2);
                List<Future<?>> both = new ArrayList<>();
                for (List<Long> ids :
                        List.of(
                                List.of(zero.getId(), one.getId()),
                                List.of(one.getId(), zero.getId()))) {
                    both.add(
                            pool.submit(
                                    () -> {
                                        barrier.await(5, TimeUnit.SECONDS);
                                        recorder.save(
                                                Games.completed(ids, GameMode.QUICK, manual()));
                                        return null;
                                    }));
                }
                for (Future<?> saving : both) {
                    saving.get(30, TimeUnit.SECONDS); // 교착이면 여기서 예외
                }
            }
        }

        for (User member : List.of(zero, one)) {
            User now = users.findById(member.getId()).orElseThrow();
            int sum =
                    jdbc.queryForObject(
                            "SELECT SUM(mmr_delta) FROM game_player WHERE user_id = ?",
                            Integer.class,
                            member.getId());
            assertThat(now.getRatedGames()).isEqualTo(rounds * 2);
            assertThat(now.getMmr()).isEqualTo(1000 + sum);
        }
    }

    private static List<GameLogEntry> manual() {
        return List.of(Games.start(T0), Games.thrown(1, T1));
    }

    private FinishedGame quick(List<GameLogEntry> log) {
        return Games.completed(List.of(zero.getId(), one.getId()), GameMode.QUICK, log);
    }

    private void assertRating(User member, int mmr, int ratedGames) {
        User now = users.findById(member.getId()).orElseThrow();
        assertThat(now.getMmr()).isEqualTo(mmr);
        assertThat(now.getRatedGames()).isEqualTo(ratedGames);
    }

    private List<Integer> deltas(FinishedGame finished) {
        Long id = games.findByGameKey(finished.session().gameId()).orElseThrow().getId();
        return players.findByGameIdInOrderBySeat(List.of(id)).stream()
                .map(GamePlayerRecord::getMmrDelta)
                .toList();
    }

    private FinishedGame game(List<GameLogEntry> log) {
        return Games.completed(List.of(zero.getId(), one.getId()), log);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
