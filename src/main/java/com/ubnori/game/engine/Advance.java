package com.ubnori.game.engine;

import java.util.List;

/**
 * 말이 앞으로 나아간 결과.
 *
 * @param nodes 지나간 칸을 순서대로(도착한 칸 포함). 완주(날기)했다면 마지막으로 밟은 칸까지이고 도착점(참먹이)은 담기지 않는다. 비어 있을 수 있다(출발점에서
 *     한 번에 완주하는 일은 윷판 크기상 없지만 규칙상 허용된다).
 * @param finished 참먹이에 닿거나 지나쳐 판을 나갔다(날기)
 */
public record Advance(List<Integer> nodes, boolean finished) {

    public Advance {
        nodes = List.copyOf(nodes);
    }

    /** 멈춘 칸. 완주했다면 판 위에 없으므로 {@link IllegalStateException}. */
    public int destination() {
        if (finished) {
            throw new IllegalStateException("완주한 말은 판 위에 칸이 없다.");
        }
        return nodes.getLast();
    }
}
