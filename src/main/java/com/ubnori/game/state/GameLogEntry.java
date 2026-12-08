package com.ubnori.game.state;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.MoveStep;
import com.ubnori.game.engine.YutResult;
import java.time.Instant;
import java.util.List;

/**
 * 수 기록 한 건. 행동 하나가 항목 하나다. 판이 끝나면 {@code game.record}가 던지기와 이동을 DB에 옮긴다. 항목의 이름과 {@link Kind}는
 * Redis 저장 형식의 일부다.
 *
 * @param seq 그 행동으로 바뀐 상태 번호. 시작 항목은 0
 * @param seat 행동한 자리. 기권이면 진 자리, 시작 항목은 null
 * @param auto 서버가 대신 했다
 * @param at 행동한 시각
 * @param result 던진 결과(THROW) 또는 쓴 결과(MOVE). 그 밖에는 null
 * @param pieceIds 움직인 말(MOVE). 그 밖에는 빈 목록
 * @param fromNode 출발한 칸(MOVE)
 * @param toNode 멈춘 칸(MOVE). 났거나 대기로 돌아가면 null
 * @param finished 말이 났다
 * @param capturedPieceIds 이번에 잡은 상대 말
 */
public record GameLogEntry(
        long seq,
        Kind kind,
        Integer seat,
        boolean auto,
        Instant at,
        YutResult result,
        List<Integer> pieceIds,
        Integer fromNode,
        Integer toNode,
        boolean finished,
        List<Integer> capturedPieceIds) {

    public enum Kind {
        START,
        THROW,
        MOVE,
        FORFEIT
    }

    public GameLogEntry {
        pieceIds = pieceIds == null ? List.of() : List.copyOf(pieceIds);
        capturedPieceIds = capturedPieceIds == null ? List.of() : List.copyOf(capturedPieceIds);
    }

    /** 판을 만든 시각. */
    static GameLogEntry start(Instant at) {
        return new GameLogEntry(
                0, Kind.START, null, false, at, null, List.of(), null, null, false, List.of());
    }

    /** 행동 하나에서 일어난 일로 항목을 만든다. 던지기도 이동도 없이 끝났으면 기권이다. */
    static GameLogEntry of(long seq, boolean auto, Instant at, List<GameEvent> events) {
        List<Integer> captured =
                events.stream()
                        .filter(GameEvent.Captured.class::isInstance)
                        .flatMap(e -> ((GameEvent.Captured) e).pieceIds().stream())
                        .toList();
        for (GameEvent event : events) {
            if (event instanceof GameEvent.Thrown thrown) {
                return new GameLogEntry(
                        seq,
                        Kind.THROW,
                        thrown.seat(),
                        auto,
                        at,
                        thrown.result(),
                        List.of(),
                        null,
                        null,
                        false,
                        List.of());
            }
            if (event instanceof GameEvent.Moved moved) {
                MoveStep step = moved.step();
                return new GameLogEntry(
                        seq,
                        Kind.MOVE,
                        moved.seat(),
                        auto,
                        at,
                        step.result(),
                        step.pieceIds(),
                        step.from(),
                        step.to(),
                        step.finished(),
                        captured);
            }
        }
        for (GameEvent event : events) {
            if (event instanceof GameEvent.GameOver over) {
                return new GameLogEntry(
                        seq,
                        Kind.FORFEIT,
                        1 - over.winnerSeat(),
                        auto,
                        at,
                        null,
                        List.of(),
                        null,
                        null,
                        false,
                        List.of());
            }
        }
        throw new IllegalArgumentException("기록할 행동이 없다: " + events);
    }
}
