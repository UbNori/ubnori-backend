package com.ubnori.game.engine;

import java.util.List;

/**
 * 말 하나가 이동한 한 걸음. 화면이 이동을 연출하고 판 기록(수 로그)에 남기는 데 쓴다.
 *
 * @param pieceId 움직인 말
 * @param result 쓴 던지기 결과
 * @param from 출발한 칸. 입학 대기에서 판에 오른 말은 {@link Board#START}
 * @param path 지나간 칸을 순서대로(도착 칸 포함, 날기라면 마지막으로 밟은 칸까지). 빽도는 물러난 칸 하나
 * @param to 멈춘 칸. 날기이거나 입학 대기로 돌아갔다면 {@code null}
 * @param finished 날기(완주)했다
 * @param returnedToWaiting 빽도로 입학 대기로 돌아갔다
 */
public record MoveStep(
        int pieceId,
        YutResult result,
        int from,
        List<Integer> path,
        Integer to,
        boolean finished,
        boolean returnedToWaiting) {

    public MoveStep {
        path = List.copyOf(path);
    }
}
