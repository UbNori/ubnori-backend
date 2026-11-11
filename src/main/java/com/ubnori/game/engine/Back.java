package com.ubnori.game.engine;

import java.util.List;

/**
 * 빽도로 뒤로 물러난 결과.
 *
 * @param trail 물러난 뒤의 발자취(출발점부터 지금 칸까지). 출발점(입학 대기)으로 돌아갔다면 비어 있다.
 * @param toWaiting 첫 칸에서 빽도를 써서 출발점(입학 대기)으로 돌아갔다
 */
public record Back(List<Integer> trail, boolean toWaiting) {

    public Back {
        trail = List.copyOf(trail);
    }

    /** 물러난 뒤 서 있는 칸. 입학 대기로 돌아갔다면 판 위에 없으므로 {@link IllegalStateException}. */
    public int destination() {
        if (toWaiting) {
            throw new IllegalStateException("입학 대기로 돌아간 말은 판 위에 칸이 없다.");
        }
        return trail.getLast();
    }
}
