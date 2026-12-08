package com.ubnori.game.state;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Piece;
import com.ubnori.game.engine.PieceState;
import com.ubnori.game.engine.Side;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link GameSession}을 Redis에 넣는 JSON으로 바꾼다.
 *
 * <p>엔진 클래스를 그대로 직렬화하지 않고 저장 전용 모양을 따로 둔다. 서버를 새 버전으로 바꾸는 동안에도 진행 중인 게임이 Redis에 남아 있으므로, 엔진 코드의 이름을
 * 바꿔도 저장 형식은 그대로여야 하기 때문이다. 형식을 바꿀 때는 {@link #FORMAT_VERSION}을 올리고 이전 형식을 읽는 길을 남긴다. {@link
 * YutResult}와 {@link PieceState}의 이름은 저장 형식의 일부다.
 *
 * <p>읽을 때는 엔진의 생성자를 거치므로, 규칙상 불가능한 상태(같은 칸에 두 편의 말 등)는 읽히지 않는다.
 */
@Component
class GameStateCodec {

    static final int FORMAT_VERSION = 3;

    /**
     * 버전 1은 마감·연속 시간 초과·끝난 이유가 없다. 읽으면 마감 없음, 연속 0, 끝난 이유 없음으로 본다. 버전 2는 판 종류가 없다. 읽으면 빠른 대전으로 본다.
     */
    private static final int OLDEST_READABLE_VERSION = 1;

    /** API 응답용 JSON 설정(spring.jackson)을 바꿔도 저장 형식이 따라 바뀌지 않게, 앱 공용 설정을 쓰지 않는다. */
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    String encode(GameSession session) {
        return objectMapper.writeValueAsString(Stored.from(session));
    }

    GameSession decode(String json) {
        Stored stored = objectMapper.readValue(json, Stored.class);
        if (stored.version() < OLDEST_READABLE_VERSION || stored.version() > FORMAT_VERSION) {
            throw new IllegalStateException("읽을 수 없는 게임 저장 형식이다: " + stored.version());
        }
        return stored.toSession();
    }

    /** 수 기록 항목. 항목의 필드 이름이 저장 형식이다. */
    String encodeLog(GameLogEntry entry) {
        return objectMapper.writeValueAsString(entry);
    }

    GameLogEntry decodeLog(String json) {
        return objectMapper.readValue(json, GameLogEntry.class);
    }

    /** 저장 형식. 말 번호는 목록에서의 위치다. */
    record Stored(
            int version,
            String gameId,
            List<Long> playerIds,
            long seq,
            int currentSeat,
            Integer winnerSeat,
            StoredTurn turn,
            List<List<StoredPiece>> sides,
            Long turnDeadlineMillis,
            List<Integer> timeoutStreaks,
            String endReason,
            String mode) {

        static Stored from(GameSession session) {
            Game game = session.game();
            Turn turn = game.turn();
            return new Stored(
                    FORMAT_VERSION,
                    session.gameId(),
                    session.playerIds(),
                    session.seq(),
                    game.currentSeat(),
                    game.winnerSeat(),
                    new StoredTurn(turn.pending(), turn.throwsLeft(), turn.bonusThrows()),
                    game.sides().stream()
                            .map(
                                    side ->
                                            side.pieces().stream()
                                                    .map(p -> new StoredPiece(p.state(), p.trail()))
                                                    .toList())
                            .toList(),
                    session.turnDeadline() == null ? null : session.turnDeadline().toEpochMilli(),
                    session.timeoutStreaks(),
                    session.endReason() == null ? null : session.endReason().name(),
                    session.mode().name());
        }

        GameSession toSession() {
            Game game =
                    new Game(
                            sides.stream().map(Stored::toSide).toList(),
                            currentSeat,
                            new Turn(turn.pending(), turn.throwsLeft(), turn.bonusThrows()),
                            winnerSeat);
            return new GameSession(
                    gameId,
                    playerIds,
                    seq,
                    game,
                    turnDeadlineMillis == null ? null : Instant.ofEpochMilli(turnDeadlineMillis),
                    timeoutStreaks == null ? List.of(0, 0) : timeoutStreaks,
                    endReason == null ? null : GameEvent.GameOver.Reason.valueOf(endReason),
                    mode == null ? GameMode.QUICK : GameMode.valueOf(mode));
        }

        private static Side toSide(List<StoredPiece> stored) {
            List<Piece> pieces = new ArrayList<>();
            for (int id = 0; id < stored.size(); id += 1) {
                pieces.add(new Piece(id, stored.get(id).state(), stored.get(id).trail()));
            }
            return new Side(pieces);
        }
    }

    record StoredTurn(List<YutResult> pending, int throwsLeft, int bonusThrows) {}

    record StoredPiece(PieceState state, List<Integer> trail) {}
}
