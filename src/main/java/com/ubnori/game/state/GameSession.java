package com.ubnori.game.state;

import com.ubnori.game.engine.Game;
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
 */
public record GameSession(String gameId, List<Long> playerIds, long seq, Game game) {

    public GameSession {
        Objects.requireNonNull(gameId, "gameId");
        Objects.requireNonNull(game, "game");
        playerIds = List.copyOf(playerIds);
        if (playerIds.size() != Game.SEATS || playerIds.stream().distinct().count() != Game.SEATS) {
            throw new IllegalArgumentException("서로 다른 두 사람이 필요하다: " + playerIds);
        }
        if (seq < 0) {
            throw new IllegalArgumentException("상태 번호는 0 이상이다: " + seq);
        }
    }

    /** 이 회원의 자리. 참가자가 아니면 비어 있다. */
    public OptionalInt seatOf(long userId) {
        int seat = playerIds.indexOf(userId);
        return seat < 0 ? OptionalInt.empty() : OptionalInt.of(seat);
    }

    /** 행동 하나를 반영한 다음 상태. */
    GameSession advance(Game next) {
        return new GameSession(gameId, playerIds, seq + 1, next);
    }
}
