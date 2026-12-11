package com.ubnori.game.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameMode;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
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

/**
 * 판을 저장할 때 학교 승·패가 쌓이는 규칙. 상한은 주 2·시즌 3으로 줄여 둔다. 자리 1이 항상 이기므로 {@code List.of(가, 나)}로 저장하면 나가 이긴다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        properties = {"ubnori.ranking.school.week-cap=2", "ubnori.ranking.school.season-cap=3"})
class SchoolScoreRecordingTest {

    private static final String TUESDAY = "2026-12-08T10:00:00";

    @Autowired GameRecorder recorder;
    @Autowired GameRecordRepository games;
    @Autowired GamePlayerRecordRepository players;
    @Autowired UniversityRepository universities;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private RecordFixtures fixtures;
    private University schoolA;
    private University schoolB;
    private University schoolC;
    private User zero;
    private User one;
    private User two;

    @BeforeEach
    void setUp() {
        fixtures = new RecordFixtures(universities, users, jdbc, redis);
        schoolA = fixtures.school("가대");
        schoolB = fixtures.school("나대");
        schoolC = fixtures.school("다대");
        zero = fixtures.member("영", schoolA);
        one = fixtures.member("일", schoolB);
        two = fixtures.member("이", schoolC);
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    @Test
    void 점수에_넣는_판은_이긴_학교에_승_진_학교에_패를_주간과_시즌에_쌓는다() {
        FinishedGame finished = save(zero, one, TUESDAY);

        assertThat(scores(schoolB)).containsExactly("SEASON 2026-10-01 1-0", "WEEK 2026-12-07 1-0");
        assertThat(scores(schoolA)).containsExactly("SEASON 2026-10-01 0-1", "WEEK 2026-12-07 0-1");
        assertThat(counted(finished)).containsExactly(true, true);
    }

    @Test
    void 같은_학교끼리의_판은_그_학교에_승과_패가_하나씩이다() {
        User mate = fixtures.member("동", schoolA);

        FinishedGame finished = save(zero, mate, TUESDAY);

        assertThat(scores(schoolA)).containsExactly("SEASON 2026-10-01 1-1", "WEEK 2026-12-07 1-1");
        assertThat(counted(finished)).containsExactly(true, true);
    }

    @Test
    void 친선전은_학교_기록도_시즌도_만들지_않는다() {
        FinishedGame finished = save(zero, one, TUESDAY, GameMode.FRIENDLY, manual(TUESDAY));

        assertThat(count("university_score")).isZero();
        assertThat(count("season")).isZero();
        assertThat(counted(finished)).containsExactly(false, false);
    }

    @Test
    void 사람이_직접_둔_수가_없는_빠른_대전은_학교_기록에_넣지_않는다() {
        Instant at = seoul(TUESDAY);
        FinishedGame finished =
                save(
                        zero,
                        one,
                        TUESDAY,
                        GameMode.QUICK,
                        List.of(Games.start(at), Games.autoThrown(1, at), Games.forfeit(2, at)));

        assertThat(count("university_score")).isZero();
        assertThat(counted(finished)).containsExactly(false, false);
    }

    @Test
    void 학교가_없는_회원은_그쪽만_빠진다() {
        User none = fixtures.member("무", null);

        FinishedGame finished = save(none, one, TUESDAY);

        assertThat(counted(finished)).containsExactly(false, true);
        assertThat(scores(schoolB)).containsExactly("SEASON 2026-10-01 1-0", "WEEK 2026-12-07 1-0");
        assertThat(count("university_score")).isEqualTo(2);
    }

    @Test
    void 주_상한을_넘은_회원의_판은_그_회원_쪽만_빠지고_점수는_그대로_바뀐다() {
        save(zero, one, "2026-12-08T10:00:00");
        save(zero, one, "2026-12-09T10:00:00");

        FinishedGame third = save(zero, two, "2026-12-10T10:00:00");

        assertThat(counted(third)).containsExactly(false, true);
        assertThat(scores(schoolC)).containsExactly("SEASON 2026-10-01 1-0", "WEEK 2026-12-07 1-0");
        assertThat(scores(schoolA)).containsExactly("SEASON 2026-10-01 0-2", "WEEK 2026-12-07 0-2");
        // 학교 기록에서만 빠진다. MMR에는 반영했다.
        assertThat(users.findById(zero.getId()).orElseThrow().getRatedGames()).isEqualTo(3);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT mmr_delta FROM game_player WHERE game_id = ? AND user_id = ?",
                                Integer.class,
                                gameId(third),
                                zero.getId()))
                .isNotNull();
    }

    @Test
    void 일요일에_둔_판도_그_주의_상한에_센다() {
        save(zero, one, "2026-12-07T00:00:00");
        save(zero, one, "2026-12-13T10:00:00");

        FinishedGame third = save(zero, one, "2026-12-13T20:00:00");

        assertThat(counted(third)).containsExactly(false, false);
    }

    @Test
    void 지난_주_일요일_밤의_판은_새_주의_상한에_세지_않는다() {
        save(zero, one, "2026-12-13T20:00:00");
        save(zero, one, "2026-12-13T23:00:00");

        FinishedGame monday = save(zero, one, "2026-12-14T00:30:00");

        assertThat(counted(monday)).containsExactly(true, true);
    }

    @Test
    void 다음_주가_되면_다시_들어간다() {
        save(zero, one, "2026-12-08T10:00:00");
        save(zero, one, "2026-12-09T10:00:00");

        FinishedGame nextWeek = save(zero, one, "2026-12-15T10:00:00");

        assertThat(counted(nextWeek)).containsExactly(true, true);
        assertThat(scores(schoolA))
                .containsExactly(
                        "SEASON 2026-10-01 0-3", "WEEK 2026-12-07 0-2", "WEEK 2026-12-14 0-1");
    }

    @Test
    void 시즌_상한을_넘으면_주가_달라도_빠지고_다음_시즌에는_다시_들어간다() {
        save(zero, one, "2026-12-01T10:00:00");
        save(zero, one, "2026-12-08T10:00:00");
        save(zero, one, "2026-12-15T10:00:00");

        FinishedGame fourth = save(zero, one, "2026-12-22T10:00:00");
        FinishedGame nextSeason = save(zero, one, "2027-01-05T10:00:00");

        assertThat(counted(fourth)).containsExactly(false, false);
        assertThat(counted(nextSeason)).containsExactly(true, true);
        assertThat(scores(schoolA))
                .contains("SEASON 2026-10-01 0-3", "SEASON 2027-01-01 0-1", "WEEK 2027-01-04 0-1");
    }

    @Test
    void 일요일_자정_직전과_월요일_영시는_다른_주에_쌓인다() {
        save(zero, one, "2026-12-13T23:59:59");
        save(zero, one, "2026-12-14T00:00:00");

        assertThat(scores(schoolB))
                .containsExactly(
                        "SEASON 2026-10-01 2-0", "WEEK 2026-12-07 1-0", "WEEK 2026-12-14 1-0");
    }

    @Test
    void 십이월_삼십일일_밤과_새해_영시는_다른_시즌에_쌓인다() {
        save(zero, one, "2026-12-31T23:59:59");
        save(zero, one, "2027-01-01T00:00:00");

        assertThat(scores(schoolB))
                .containsExactly(
                        "SEASON 2026-10-01 1-0", "SEASON 2027-01-01 1-0", "WEEK 2026-12-28 2-0");
    }

    @Test
    void 같은_판을_두_번_저장하면_학교_기록은_한_판만큼이다() {
        FinishedGame finished = quick(zero, one, TUESDAY);
        recorder.save(finished);

        assertThatThrownBy(() -> recorder.save(finished))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(scores(schoolB)).containsExactly("SEASON 2026-10-01 1-0", "WEEK 2026-12-07 1-0");
        assertThat(scores(schoolA)).containsExactly("SEASON 2026-10-01 0-1", "WEEK 2026-12-07 0-1");
    }

    @Test
    void 저장_중간에_실패하면_학교_기록도_남지_않는다() {
        Instant at = seoul(TUESDAY);
        FinishedGame broken =
                Games.completed(
                        List.of(zero.getId(), one.getId()),
                        GameMode.QUICK,
                        List.of(Games.thrown(1, at), Games.thrown(1, at)));

        assertThatThrownBy(() -> recorder.save(broken))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(count("university_score")).isZero();
        assertThat(count("season")).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_player", Integer.class)).isZero();
    }

    @Test
    void 같은_회원의_두_판이_상한_바로_아래에서_동시에_저장되면_한_판만_들어간다() throws Exception {
        save(zero, one, "2026-12-08T10:00:00"); // 영의 주 반영 판 1 (상한 2)
        FinishedGame withOne = quick(zero, one, "2026-12-09T10:00:00");
        FinishedGame withTwo = quick(zero, two, "2026-12-09T11:00:00");
        CyclicBarrier barrier = new CyclicBarrier(2);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<?>> both = new ArrayList<>();
            for (FinishedGame finished : List.of(withOne, withTwo)) {
                both.add(
                        pool.submit(
                                () -> {
                                    barrier.await(5, TimeUnit.SECONDS);
                                    recorder.save(finished);
                                    return null;
                                }));
            }
            for (Future<?> saving : both) {
                saving.get(30, TimeUnit.SECONDS);
            }
        }

        int mine =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM game_player WHERE user_id = ? AND school_counted",
                        Integer.class,
                        zero.getId());
        assertThat(mine).isEqualTo(2); // 처음 판 하나 + 동시에 들어온 둘 중 하나
        assertThat(counted(withOne).get(0) ^ counted(withTwo).get(0)).isTrue();
        // 상대 쪽은 둘 다 들어갔다.
        assertThat(counted(withOne).get(1)).isTrue();
        assertThat(counted(withTwo).get(1)).isTrue();
    }

    private FinishedGame save(User first, User second, String seoulTime) {
        FinishedGame finished = quick(first, second, seoulTime);
        recorder.save(finished);
        return finished;
    }

    private FinishedGame save(
            User first, User second, String seoulTime, GameMode mode, List<GameLogEntry> log) {
        FinishedGame finished = Games.completed(List.of(first.getId(), second.getId()), mode, log);
        recorder.save(finished);
        return finished;
    }

    private FinishedGame quick(User first, User second, String seoulTime) {
        return Games.completed(
                List.of(first.getId(), second.getId()), GameMode.QUICK, manual(seoulTime));
    }

    private static List<GameLogEntry> manual(String seoulTime) {
        Instant at = seoul(seoulTime);
        return List.of(Games.start(at), Games.thrown(1, at));
    }

    private static Instant seoul(String seoulTime) {
        return LocalDateTime.parse(seoulTime).atZone(ZoneId.of("Asia/Seoul")).toInstant();
    }

    private List<String> scores(University school) {
        return jdbc.queryForList(
                "SELECT CONCAT(period_kind, ' ', period_start, ' ', wins, '-', losses)"
                        + " FROM university_score WHERE university_id = ?"
                        + " ORDER BY period_kind, period_start",
                String.class,
                school.getId());
    }

    private long gameId(FinishedGame finished) {
        return games.findByGameKey(finished.session().gameId()).orElseThrow().getId();
    }

    private List<Boolean> counted(FinishedGame finished) {
        return players.findByGameIdInOrderBySeat(List.of(gameId(finished))).stream()
                .map(GamePlayerRecord::isSchoolCounted)
                .toList();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
