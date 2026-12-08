package com.ubnori.game.record.dto;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.record.GameResult;
import com.ubnori.game.state.GameMode;
import java.time.Instant;

/** 내 전적의 한 줄. {@code result}와 {@code finishedPieces}는 조회한 회원의 것이다. */
public record GameSummaryResponse(
        String gameId,
        GameMode mode,
        GameResult result,
        GameEvent.GameOver.Reason endReason,
        int finishedPieces,
        Opponent opponent,
        Instant endedAt) {

    public record Opponent(String nickname, GameSchool university, int finishedPieces) {}
}
