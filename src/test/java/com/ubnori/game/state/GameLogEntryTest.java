package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.MoveStep;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class GameLogEntryTest {

    private static final Instant AT = Instant.parse("2026-12-08T01:02:03.456Z");

    @Test
    void 던지기는_결과만_담는다() {
        GameLogEntry entry =
                GameLogEntry.of(
                        3, true, AT, List.of(new GameEvent.Thrown(1, YutResult.MO, Turn.start())));

        assertThat(entry)
                .isEqualTo(
                        new GameLogEntry(
                                3,
                                GameLogEntry.Kind.THROW,
                                1,
                                true,
                                AT,
                                YutResult.MO,
                                List.of(),
                                null,
                                null,
                                false,
                                List.of()));
    }

    @Test
    void 업은_말의_이동과_잡기를_담는다() {
        MoveStep step =
                new MoveStep(
                        List.of(0, 2), YutResult.GAE, 3, List.of(4, 5), 5, false, false, List.of());

        GameLogEntry entry =
                GameLogEntry.of(
                        4,
                        false,
                        AT,
                        List.of(
                                new GameEvent.Moved(0, step, Turn.start()),
                                new GameEvent.Captured(0, 1, List.of(1, 3), 5)));

        assertThat(entry.kind()).isEqualTo(GameLogEntry.Kind.MOVE);
        assertThat(entry.seat()).isZero();
        assertThat(entry.result()).isEqualTo(YutResult.GAE);
        assertThat(entry.pieceIds()).containsExactly(0, 2);
        assertThat(entry.fromNode()).isEqualTo(3);
        assertThat(entry.toNode()).isEqualTo(5);
        assertThat(entry.capturedPieceIds()).containsExactly(1, 3);
    }

    @Test
    void 대기로_돌아가거나_난_이동은_도착_칸이_비어_있다() {
        MoveStep back =
                new MoveStep(
                        List.of(1), YutResult.BACK_DO, 1, List.of(0), null, false, true, List.of());
        MoveStep out =
                new MoveStep(
                        List.of(2), YutResult.DO, 19, List.of(0), null, true, false, List.of());

        GameLogEntry returned =
                GameLogEntry.of(1, false, AT, List.of(new GameEvent.Moved(0, back, Turn.start())));
        GameLogEntry finished =
                GameLogEntry.of(2, false, AT, List.of(new GameEvent.Moved(0, out, Turn.start())));

        assertThat(returned.toNode()).isNull();
        assertThat(returned.finished()).isFalse();
        assertThat(finished.toNode()).isNull();
        assertThat(finished.finished()).isTrue();
    }

    @Test
    void 말을_낸_마지막_이동은_기권이_아니라_이동이다() {
        MoveStep out =
                new MoveStep(
                        List.of(3), YutResult.DO, 19, List.of(0), null, true, false, List.of());

        GameLogEntry entry =
                GameLogEntry.of(
                        9,
                        false,
                        AT,
                        List.of(
                                new GameEvent.Moved(0, out, Turn.start()),
                                new GameEvent.GradeUp(0, 4),
                                new GameEvent.GameOver(0, GameEvent.GameOver.Reason.COMPLETED)));

        assertThat(entry.kind()).isEqualTo(GameLogEntry.Kind.MOVE);
    }

    @Test
    void 기권은_진_자리로_남는다() {
        GameLogEntry entry =
                GameLogEntry.of(
                        5,
                        true,
                        AT,
                        List.of(new GameEvent.GameOver(0, GameEvent.GameOver.Reason.IDLE_FORFEIT)));

        assertThat(entry.kind()).isEqualTo(GameLogEntry.Kind.FORFEIT);
        assertThat(entry.seat()).isEqualTo(1);
        assertThat(entry.result()).isNull();
    }
}
