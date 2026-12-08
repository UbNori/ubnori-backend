package com.ubnori.game.record;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Piece;
import com.ubnori.game.engine.PieceState;
import com.ubnori.game.engine.Side;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSession;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 테스트가 저장기에 직접 넣는 끝난 판. */
final class Games {

    private Games() {}

    /** 친선전. 자리 1이 말 넷을 모두 내 이겼고 자리 0은 하나를 냈다. */
    static FinishedGame completed(List<Long> playerIds, List<GameLogEntry> log) {
        return completed(playerIds, GameMode.FRIENDLY, log);
    }

    static FinishedGame completed(List<Long> playerIds, GameMode mode, List<GameLogEntry> log) {
        Game game = new Game(List.of(side(1), side(4)), 1, Turn.start(), 1);
        GameSession session =
                new GameSession(
                        UUID.randomUUID().toString(),
                        playerIds,
                        log.size(),
                        game,
                        null,
                        List.of(0, 0),
                        GameEvent.GameOver.Reason.COMPLETED,
                        mode);
        return new FinishedGame(session, log);
    }

    static GameLogEntry start(Instant at) {
        return new GameLogEntry(
                0, GameLogEntry.Kind.START, null, false, at, null, null, null, null, false, null);
    }

    static GameLogEntry thrown(long seq, Instant at) {
        return new GameLogEntry(
                seq,
                GameLogEntry.Kind.THROW,
                1,
                false,
                at,
                YutResult.MO,
                null,
                null,
                null,
                false,
                null);
    }

    /** 서버가 대신 던진 것. */
    static GameLogEntry autoThrown(long seq, Instant at) {
        return new GameLogEntry(
                seq,
                GameLogEntry.Kind.THROW,
                1,
                true,
                at,
                YutResult.MO,
                null,
                null,
                null,
                false,
                null);
    }

    static GameLogEntry moved(long seq, Instant at) {
        return new GameLogEntry(
                seq,
                GameLogEntry.Kind.MOVE,
                1,
                true,
                at,
                YutResult.MO,
                List.of(0, 2),
                0,
                5,
                false,
                List.of(1));
    }

    static GameLogEntry forfeit(long seq, Instant at) {
        return new GameLogEntry(
                seq, GameLogEntry.Kind.FORFEIT, 0, true, at, null, null, null, null, false, null);
    }

    private static Side side(int finished) {
        List<Piece> pieces = new ArrayList<>(Side.initial().pieces());
        for (int id = 0; id < finished; id += 1) {
            pieces.set(id, new Piece(id, PieceState.FINISHED, List.of()));
        }
        return new Side(pieces);
    }
}
