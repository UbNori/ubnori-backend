package com.ubnori.game.state;

import java.util.List;

/**
 * 저장을 기다리는 끝난 판.
 *
 * @param session 끝난 상태
 * @param log 수 기록(일어난 순서). 배포 순간에 진행 중이던 판은 앞부분이 없을 수 있다
 */
public record FinishedGame(GameSession session, List<GameLogEntry> log) {

    public FinishedGame {
        log = List.copyOf(log);
    }
}
