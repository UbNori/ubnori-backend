package com.ubnori.game.record.dto;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.record.GameResult;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.game.state.GameMode;
import java.time.Instant;
import java.util.List;

/**
 * 끝난 판 하나.
 *
 * @param mySeat 조회한 회원의 자리
 * @param players 자리 순서
 * @param moves 상태 번호 순서의 던지기·이동. 기권은 수가 아니라 {@code endReason}에 있다
 */
public record GameDetailResponse(
        String gameId,
        GameMode mode,
        GameEvent.GameOver.Reason endReason,
        Instant startedAt,
        Instant endedAt,
        int mySeat,
        List<Player> players,
        List<Move> moves) {

    /**
     * @param mmrDelta 이 판의 MMR 증감. 점수에 넣지 않은 판이면 null
     * @param schoolCounted 이 판을 이 사람의 학교 기록에 넣었다. 점수에 넣지 않은 판, 학교가 없는 회원, 주·시즌 상한을 넘긴 회원은 false
     */
    public record Player(
            int seat,
            String nickname,
            GameSchool university,
            int finishedPieces,
            GameResult result,
            Integer mmrDelta,
            boolean schoolCounted) {}

    /**
     * @param type {@code THROW} 또는 {@code MOVE}
     * @param throwResult 던진 결과 또는 이동에 쓴 결과
     * @param toNode 멈춘 칸. 났거나 대기로 돌아갔으면 null
     * @param auto 서버가 대신 했다
     */
    public record Move(
            long seq,
            int seat,
            GameLogEntry.Kind type,
            YutResult throwResult,
            List<Integer> pieceIds,
            Integer fromNode,
            Integer toNode,
            boolean finished,
            List<Integer> capturedPieceIds,
            boolean auto,
            Instant createdAt) {}
}
