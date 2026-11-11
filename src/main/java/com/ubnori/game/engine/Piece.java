package com.ubnori.game.engine;

import java.util.List;

/**
 * 말 하나. 판 위에 있을 때는 지나온 칸을 모두 담은 발자취(trail)를 가진다(빽도로 온 길을 되짚기 위해서, {@link Board} 참고).
 *
 * @param id 말 번호(0~3)
 * @param trail 판 위의 말은 출발점 0으로 시작해 지금 칸으로 끝나는 모든 칸. 입학 대기·날기를 마친 말은 비어 있다
 */
public record Piece(int id, PieceState state, List<Integer> trail) {

    public Piece {
        trail = List.copyOf(trail);
        boolean onBoard = state == PieceState.ON_BOARD;
        if (onBoard != (trail.size() >= 2)) {
            throw new IllegalArgumentException("판 위의 말만 발자취(길이 2 이상)를 가진다: " + state + " " + trail);
        }
        if (onBoard
                && (trail.getFirst() != Board.START
                        || !Board.isNode(trail.getLast())
                        || trail.getLast() == Board.START)) {
            throw new IllegalArgumentException("발자취는 출발점으로 시작해 판 위의 칸으로 끝나야 한다: " + trail);
        }
    }

    public static Piece waiting(int id) {
        return new Piece(id, PieceState.WAITING, List.of());
    }

    /** 지금 서 있는 칸. 판 위의 말만 있다. */
    public int node() {
        if (state != PieceState.ON_BOARD) {
            throw new IllegalStateException("판 위의 말이 아니다: " + state);
        }
        return trail.getLast();
    }

    public boolean isOnBoard() {
        return state == PieceState.ON_BOARD;
    }

    public boolean isFinished() {
        return state == PieceState.FINISHED;
    }
}
