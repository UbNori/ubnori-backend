package com.ubnori.admin.dto;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.record.GameRecord;
import com.ubnori.game.state.GameMode;
import com.ubnori.global.time.Times;
import java.time.Instant;

/** 신고한 판. */
public record ReportedGame(
        String gameId,
        GameMode mode,
        GameEvent.GameOver.Reason endReason,
        Instant startedAt,
        Instant endedAt) {

    public static ReportedGame from(GameRecord game) {
        return new ReportedGame(
                game.getGameKey(),
                game.getMode(),
                game.getEndReason(),
                Times.toInstant(game.getStartedAt()),
                Times.toInstant(game.getEndedAt()));
    }
}
