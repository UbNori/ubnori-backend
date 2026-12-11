package com.ubnori.game.record.dto;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.record.GameResult;
import com.ubnori.game.state.GameMode;
import java.time.Instant;

/**
 * 내 전적의 한 줄. {@code result}·{@code finishedPieces}·{@code mmrDelta}는 조회한 회원의 것이다. {@code mmrDelta}는
 * 점수에 넣지 않은 판이면 null이다. {@code schoolCounted}는 이 판을 조회한 회원의 학교 기록에 넣었는지이다.
 */
public record GameSummaryResponse(
        String gameId,
        GameMode mode,
        GameResult result,
        GameEvent.GameOver.Reason endReason,
        int finishedPieces,
        Integer mmrDelta,
        boolean schoolCounted,
        Opponent opponent,
        Instant endedAt) {

    public record Opponent(String nickname, GameSchool university, int finishedPieces) {}
}
