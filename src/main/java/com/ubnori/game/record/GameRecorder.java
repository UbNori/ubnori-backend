package com.ubnori.game.record;

import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameSession;
import com.ubnori.global.time.Times;
import com.ubnori.ranking.Elo;
import com.ubnori.ranking.SchoolScoreBook;
import com.ubnori.university.University;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 끝난 판 하나를 {@code game}·{@code game_player}·{@code game_move}에 한 트랜잭션으로 넣는다. 점수에 넣는 판이면 두 사람의 MMR도
 * 같은 트랜잭션에서 고친다(기록과 점수가 함께 남거나 함께 실패한다).
 */
@Service
public class GameRecorder {

    private final GameRecordRepository games;
    private final GamePlayerRecordRepository players;
    private final GameMoveRecordRepository moves;
    private final UserRepository users;
    private final SchoolScoreBook schoolScores;
    private final Clock clock;

    GameRecorder(
            GameRecordRepository games,
            GamePlayerRecordRepository players,
            GameMoveRecordRepository moves,
            UserRepository users,
            SchoolScoreBook schoolScores,
            Clock clock) {
        this.games = games;
        this.players = players;
        this.moves = moves;
        this.users = users;
        this.schoolScores = schoolScores;
        this.clock = clock;
    }

    /**
     * @throws org.springframework.dao.DataIntegrityViolationException 이미 저장한 판이면(그 밖의 제약 위반도 같다).
     *     아무것도 남지 않는다
     */
    @Transactional
    public void save(FinishedGame finished) {
        GameSession session = finished.session();
        int winnerSeat = session.game().winnerSeat();
        List<GameLogEntry> log = finished.log();
        // 판을 끝낸 행동이 마지막 항목이다. 시작 항목이 없으면(배포 순간에 진행 중이던 판) 시작 시각도 알 수 없다.
        Instant endedAt = log.isEmpty() ? clock.instant() : log.getLast().at();
        Instant startedAt =
                log.stream()
                        .filter(e -> e.kind() == GameLogEntry.Kind.START)
                        .map(GameLogEntry::at)
                        .findFirst()
                        .orElse(endedAt);

        // 어떤 INSERT보다 먼저 두 회원을 잠근다. 외래 키가 회원 행에 공유 잠금을 걸기 때문에, 나중에 잠그면 같은 사람의 두 판을 동시에
        // 저장할 때 서로를 기다린다.
        List<User> members = lock(session.playerIds());

        // 회원 다음에 판을 넣는다. 이미 저장한 판이면 여기서 걸린다.
        GameRecord game =
                games.save(
                        GameRecord.builder()
                                .gameKey(session.gameId())
                                .mode(session.mode())
                                .endReason(session.endReason())
                                .winnerUserId(session.playerIds().get(winnerSeat))
                                .startedAt(Times.toSeoul(startedAt))
                                .endedAt(Times.toSeoul(endedAt))
                                .build());
        Integer[] deltas = rate(session, log, members, winnerSeat);
        // 이 판의 game_player를 넣기 전에 부른다. 상한은 이전 판들만 센다.
        List<Boolean> schoolCounted =
                schoolScores.record(
                        game.getEndedAt(), schoolSides(session, members, deltas, winnerSeat));
        for (int seat = 0; seat < members.size(); seat += 1) {
            University university = members.get(seat).getUniversity();
            players.save(
                    GamePlayerRecord.builder()
                            .gameId(game.getId())
                            .userId(session.playerIds().get(seat))
                            .universityId(university == null ? null : university.getId())
                            .seat(seat)
                            .finishedPieces(session.game().side(seat).finishedCount())
                            .result(seat == winnerSeat ? GameResult.WIN : GameResult.LOSE)
                            .mmrDelta(deltas[seat])
                            .schoolCounted(schoolCounted.get(seat))
                            .build());
        }
        for (GameLogEntry entry : log) {
            if (entry.kind() == GameLogEntry.Kind.THROW || entry.kind() == GameLogEntry.Kind.MOVE) {
                moves.save(GameMoveRecord.of(game.getId(), entry));
            }
        }
    }

    private static List<SchoolScoreBook.Side> schoolSides(
            GameSession session, List<User> members, Integer[] deltas, int winnerSeat) {
        List<SchoolScoreBook.Side> sides = new ArrayList<>();
        for (int seat = 0; seat < members.size(); seat += 1) {
            University university = members.get(seat).getUniversity();
            sides.add(
                    new SchoolScoreBook.Side(
                            session.playerIds().get(seat),
                            university == null ? null : university.getId(),
                            seat == winnerSeat,
                            deltas[seat] != null));
        }
        return sides;
    }

    /** 자리 순서의 두 회원. 잠그는 순서는 회원 번호 순이다(모든 저장이 같은 순서라 서로 엇갈리지 않는다). */
    private List<User> lock(List<Long> playerIds) {
        Map<Long, User> locked = new HashMap<>();
        for (long id : playerIds.stream().sorted().toList()) {
            locked.put(id, users.findByIdForUpdate(id).orElseThrow());
        }
        return playerIds.stream().map(locked::get).toList();
    }

    /**
     * 점수에 넣는 판이면 두 회원의 MMR을 고친다.
     *
     * @return 자리 순서의 증감. 점수에 넣지 않는 판이면 둘 다 null
     */
    private static Integer[] rate(
            GameSession session, List<GameLogEntry> log, List<User> members, int winnerSeat) {
        // 둘 다 한 번도 직접 두지 않은 판은 겨룬 것이 아니다.
        if (!session.mode().countsForRanking() || log.stream().noneMatch(GameRecorder::byPlayer)) {
            return new Integer[2];
        }
        int loserSeat = 1 - winnerSeat;
        int delta = Elo.delta(members.get(winnerSeat).getMmr(), members.get(loserSeat).getMmr());
        Integer[] deltas = new Integer[2];
        deltas[winnerSeat] = delta;
        deltas[loserSeat] = -delta;
        members.get(winnerSeat).applyRatedGame(delta);
        members.get(loserSeat).applyRatedGame(-delta);
        return deltas;
    }

    private static boolean byPlayer(GameLogEntry entry) {
        return !entry.auto()
                && (entry.kind() == GameLogEntry.Kind.THROW
                        || entry.kind() == GameLogEntry.Kind.MOVE);
    }
}
