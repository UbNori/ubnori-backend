package com.ubnori.game.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.FinishedGames;
import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 실제 서비스로 판을 두고 저장기가 DB에 옮기는 것을 확인한다. 예약 실행은 꺼져 있고 {@code saveOnce()}를 직접 부른다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class GameRecordScannerTest {

    @Autowired GameRecordScanner scanner;
    @Autowired GameSessionService service;
    @Autowired FinishedGames finishedGames;
    @Autowired GameRecordRepository games;
    @Autowired GameMoveRecordRepository moves;
    @Autowired UniversityRepository universities;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean GameRecorder recorder;

    private RecordFixtures fixtures;
    private List<Long> players;

    @BeforeEach
    void setUp() {
        redis.delete(FinishedGames.KEY);
        fixtures = new RecordFixtures(universities, users, jdbc, redis);
        players =
                List.of(
                        fixtures.member("영", fixtures.school("가대")).getId(),
                        fixtures.member("일", fixtures.school("나대")).getId());
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    @Test
    void 끝까지_둔_판의_수를_다시_적용하면_마지막_말_위치와_같다() {
        GameSession last = playToEnd(GameMode.QUICK);

        assertThat(scanner.saveOnce()).isEqualTo(1);

        GameRecord game = record(last.gameId());
        assertThat(game.getMode()).isEqualTo(GameMode.QUICK);
        assertThat(game.getEndReason()).isEqualTo(GameEvent.GameOver.Reason.COMPLETED);
        assertThat(game.getStartedAt()).isBeforeOrEqualTo(game.getEndedAt());
        List<GameMoveRecord> log = moves.findByGameIdOrderBySeq(game.getId());
        assertThat(log)
                .extracting(GameMoveRecord::getSeq)
                .containsExactlyElementsOf(LongStream.rangeClosed(1, last.seq()).boxed().toList());
        Game replay = Game.start(0);
        for (GameMoveRecord move : log) {
            replay =
                    switch (move.getType()) {
                        case THROW ->
                                replay.throwSticks(move.getSeat(), move::getThrowResult).game();
                        case MOVE ->
                                replay.move(
                                                move.getSeat(),
                                                move.getThrowResult(),
                                                move.getPieceIds().getFirst())
                                        .game();
                        default -> throw new AssertionError("수가 아닌 기록: " + move.getType());
                    };
        }
        assertThat(replay.sides()).isEqualTo(last.game().sides());
        assertThat(replay.winnerSeat()).isEqualTo(last.game().winnerSeat());
    }

    @Test
    void 친선전은_친선전으로_남는다() {
        GameSession last = playToEnd(GameMode.FRIENDLY);

        scanner.saveOnce();

        assertThat(record(last.gameId()).getMode()).isEqualTo(GameMode.FRIENDLY);
    }

    @Test
    void 방치_기권은_대신_둔_수와_함께_남는다() {
        String id = service.create(players, 0).gameId();
        Instant at = Instant.now();
        GameSession session;
        do {
            at = at.plus(Duration.ofHours(1));
            session = service.runTurnTimeout(id, at).orElseThrow().session();
        } while (!session.game().isOver());

        saveNow(id);

        GameRecord game = record(id);
        assertThat(game.getEndReason()).isEqualTo(GameEvent.GameOver.Reason.IDLE_FORFEIT);
        assertThat(moves.findByGameIdOrderBySeq(game.getId()))
                .isNotEmpty()
                .allMatch(GameMoveRecord::isAuto);
    }

    @Test
    void 아무도_들어오지_않은_판도_남는다() {
        String id = abandoned();

        saveNow(id);

        GameRecord game = record(id);
        assertThat(game.getEndReason()).isEqualTo(GameEvent.GameOver.Reason.ABSENT_FORFEIT);
        assertThat(game.getWinnerUserId()).isEqualTo(players.get(1));
        assertThat(game.getStartedAt()).isBeforeOrEqualTo(game.getEndedAt());
        assertThat(moves.findByGameIdOrderBySeq(game.getId())).isEmpty();
    }

    @Test
    void 저장한_뒤에는_Redis를_정리한다() {
        String id = abandoned();

        saveNow(id);

        assertThat(redis.hasKey("game:{" + id + "}:log")).isFalse();
        assertThat(redis.getExpire("game:{" + id + "}:state", TimeUnit.SECONDS))
                .isBetween(580L, 600L);
        assertThat(redis.opsForZSet().size(FinishedGames.KEY)).isZero();
    }

    @Test
    void 저장에_실패하면_미뤘다가_다시_저장한다() {
        String id = abandoned();
        doThrow(new IllegalStateException("DB 연결 실패"))
                .doCallRealMethod()
                .when(recorder)
                .save(any());
        makeDue(id);
        long before = Instant.now().toEpochMilli();

        assertThat(scanner.saveOnce()).isZero();

        assertThat(redis.opsForZSet().score(FinishedGames.KEY, id))
                .isBetween((double) before + 5_000, (double) Instant.now().toEpochMilli() + 5_000);
        assertThat(finishedGames.find(id).orElseThrow().log()).isNotEmpty();
        assertThat(games.existsByGameKey(id)).isFalse();

        saveNow(id);

        assertThat(games.existsByGameKey(id)).isTrue();
    }

    @Test
    void 한_판의_실패가_다른_판을_막지_않는다() {
        String broken = abandoned();
        String fine = abandoned();
        doThrow(new IllegalStateException("이 판만 실패"))
                .when(recorder)
                .save(argThat(g -> g != null && g.session().gameId().equals(broken)));
        redis.opsForZSet().add(FinishedGames.KEY, broken, 0);
        redis.opsForZSet().add(FinishedGames.KEY, fine, 1);

        assertThat(scanner.saveOnce()).isEqualTo(1);

        assertThat(games.existsByGameKey(fine)).isTrue();
        assertThat(redis.opsForZSet().range(FinishedGames.KEY, 0, -1)).containsExactly(broken);
    }

    @Test
    void 이미_저장된_판은_정리만_한다() {
        String id = abandoned();
        saveNow(id);

        makeDue(id);

        assertThat(scanner.saveOnce()).isEqualTo(1);
        assertThat(count("game")).isEqualTo(1);
        assertThat(count("game_player")).isEqualTo(2);
        assertThat(redis.opsForZSet().size(FinishedGames.KEY)).isZero();
    }

    @Test
    void 두_저장기가_같은_판을_집어도_한_번만_저장된다() throws Exception {
        String id = abandoned();
        makeDue(id);
        // 둘 다 판을 읽어 저장하기 직전까지 온 뒤에 동시에 넣게 한다.
        CyclicBarrier both = new CyclicBarrier(2);
        doAnswer(
                        invocation -> {
                            both.await(10, TimeUnit.SECONDS);
                            return invocation.callRealMethod();
                        })
                .when(recorder)
                .save(any(FinishedGame.class));
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = threads.submit(scanner::saveOnce);
            Future<Integer> second = threads.submit(scanner::saveOnce);

            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            threads.shutdownNow();
        }

        assertThat(count("game")).isEqualTo(1);
        assertThat(count("game_player")).isEqualTo(2);
        assertThat(redis.opsForZSet().size(FinishedGames.KEY)).isZero();
    }

    @Test
    void 상태가_사라진_판은_목록에서_뺀다() {
        redis.opsForZSet().add(FinishedGames.KEY, UUID.randomUUID().toString(), 0);

        assertThat(scanner.saveOnce()).isEqualTo(1);

        assertThat(redis.opsForZSet().size(FinishedGames.KEY)).isZero();
        assertThat(count("game")).isZero();
    }

    /** 던지고 서버의 추천대로 옮겨 끝까지 둔다. */
    private GameSession playToEnd(GameMode mode) {
        GameSession session = service.create(players, 0, mode);
        for (int turn = 0; !session.game().isOver(); turn += 1) {
            assertThat(turn).as("판이 끝나지 않는다").isLessThan(2_000);
            Game game = session.game();
            long user = players.get(game.currentSeat());
            if (game.turn().phase() == Turn.Phase.THROW) {
                session = service.throwSticks(session.gameId(), user, session.seq()).session();
            } else {
                Game.MoveChoice choice = game.suggestMove();
                session =
                        service.move(
                                        session.gameId(),
                                        user,
                                        session.seq(),
                                        choice.result(),
                                        choice.pieceId())
                                .session();
            }
        }
        return session;
    }

    /** 아무도 들어오지 않아 이탈 기권으로 끝난 판. */
    private String abandoned() {
        String id = service.create(players, 0).gameId();
        service.runAbsence(id, 0, Instant.now().plus(Duration.ofHours(1))).orElseThrow();
        return id;
    }

    /** 시각을 앞당겨 끝낸 판은 시도 시각도 미래라서 지금으로 당긴다. */
    private void makeDue(String gameId) {
        redis.opsForZSet().add(FinishedGames.KEY, gameId, 0);
    }

    private void saveNow(String gameId) {
        makeDue(gameId);
        assertThat(scanner.saveOnce()).isEqualTo(1);
    }

    private GameRecord record(String gameId) {
        return games.findByGameKey(gameId).orElseThrow();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
