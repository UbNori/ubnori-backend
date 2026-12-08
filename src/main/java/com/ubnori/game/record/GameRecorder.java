package com.ubnori.game.record;

import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameSession;
import com.ubnori.global.time.Times;
import com.ubnori.university.University;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 끝난 판 하나를 {@code game}·{@code game_player}·{@code game_move}에 한 트랜잭션으로 넣는다. */
@Service
public class GameRecorder {

    private final GameRecordRepository games;
    private final GamePlayerRecordRepository players;
    private final GameMoveRecordRepository moves;
    private final UserRepository users;
    private final Clock clock;

    GameRecorder(
            GameRecordRepository games,
            GamePlayerRecordRepository players,
            GameMoveRecordRepository moves,
            UserRepository users,
            Clock clock) {
        this.games = games;
        this.players = players;
        this.moves = moves;
        this.users = users;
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

        // 판을 먼저 넣는다. 이미 저장한 판이면 여기서 걸린다.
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
        for (int seat = 0; seat < session.playerIds().size(); seat += 1) {
            long userId = session.playerIds().get(seat);
            players.save(
                    GamePlayerRecord.builder()
                            .gameId(game.getId())
                            .userId(userId)
                            .universityId(universityOf(userId))
                            .seat(seat)
                            .finishedPieces(session.game().side(seat).finishedCount())
                            .result(seat == winnerSeat ? GameResult.WIN : GameResult.LOSE)
                            .build());
        }
        for (GameLogEntry entry : log) {
            if (entry.kind() == GameLogEntry.Kind.THROW || entry.kind() == GameLogEntry.Kind.MOVE) {
                moves.save(GameMoveRecord.of(game.getId(), entry));
            }
        }
    }

    private Long universityOf(long userId) {
        return users.findById(userId).map(User::getUniversity).map(University::getId).orElse(null);
    }
}
