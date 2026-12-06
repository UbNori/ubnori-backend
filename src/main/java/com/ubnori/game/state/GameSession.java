package com.ubnori.game.state;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * 진행 중인 게임 한 판. 규칙 엔진의 {@link Game}에는 없는, 서버만 아는 것(누가 어느 자리인지, 상태 번호)을 붙인다.
 *
 * @param gameId 추측할 수 없는 게임 식별자(UUID)
 * @param playerIds 자리 순서대로의 회원 번호. {@code playerIds.get(0)}이 자리 0이다
 * @param seq 상태 번호. 새 게임은 0이고, 받아들인 행동(던지기·이동)마다 1씩 는다. 클라이언트는 자기가 본 번호를 함께 보내고, 재접속하면 이 번호로 놓친 것이
 *     있는지 안다
 * @param game 규칙 상태
 * @param turnDeadline 지금 행동해야 하는 마감 시각. 끝난 게임이거나 마감이 없던 옛 형식 게임이면 {@code null}
 * @param timeoutStreaks 자리별 <b>연속 시간 초과</b> 횟수(길이 2). 서버가 대신 행동하면 그 자리가 +1, 그 자리 사람이 직접 행동하면 0이 된다
 * @param endReason 끝난 이유. 진행 중이면 {@code null}
 * @param mode 판의 종류. 만들 때 정하고 바뀌지 않는다
 */
public record GameSession(
        String gameId,
        List<Long> playerIds,
        long seq,
        Game game,
        Instant turnDeadline,
        List<Integer> timeoutStreaks,
        GameEvent.GameOver.Reason endReason,
        GameMode mode) {

    public GameSession {
        Objects.requireNonNull(gameId, "gameId");
        Objects.requireNonNull(game, "game");
        Objects.requireNonNull(mode, "mode");
        playerIds = List.copyOf(playerIds);
        if (playerIds.size() != Game.SEATS || playerIds.stream().distinct().count() != Game.SEATS) {
            throw new IllegalArgumentException("서로 다른 두 사람이 필요하다: " + playerIds);
        }
        if (seq < 0) {
            throw new IllegalArgumentException("상태 번호는 0 이상이다: " + seq);
        }
        timeoutStreaks = List.copyOf(timeoutStreaks);
        if (timeoutStreaks.size() != Game.SEATS || timeoutStreaks.stream().anyMatch(n -> n < 0)) {
            throw new IllegalArgumentException("연속 시간 초과는 자리마다 0 이상이어야 한다: " + timeoutStreaks);
        }
    }

    /** 판 종류를 {@link GameMode#QUICK}으로 만든다(종류를 모르는 코드와 옛 형식을 위한 기본값). */
    public GameSession(
            String gameId,
            List<Long> playerIds,
            long seq,
            Game game,
            Instant turnDeadline,
            List<Integer> timeoutStreaks,
            GameEvent.GameOver.Reason endReason) {
        this(gameId, playerIds, seq, game, turnDeadline, timeoutStreaks, endReason, GameMode.QUICK);
    }

    /** 마감 없이, 연속 시간 초과 0, 끝난 이유 없이, 빠른 대전으로 만든다(타이머를 모르는 코드와 옛 형식을 위한 기본값). */
    public GameSession(String gameId, List<Long> playerIds, long seq, Game game) {
        this(gameId, playerIds, seq, game, null, List.of(0, 0), null);
    }

    /** 이 회원의 자리. 참가자가 아니면 비어 있다. */
    public OptionalInt seatOf(long userId) {
        int seat = playerIds.indexOf(userId);
        return seat < 0 ? OptionalInt.empty() : OptionalInt.of(seat);
    }

    /** 행동 하나를 반영한 다음 상태. 상태 번호가 1 는다. */
    GameSession next(
            Game next,
            Instant deadline,
            List<Integer> streaks,
            GameEvent.GameOver.Reason endReason) {
        return new GameSession(
                gameId, playerIds, seq + 1, next, deadline, streaks, endReason, mode);
    }
}
