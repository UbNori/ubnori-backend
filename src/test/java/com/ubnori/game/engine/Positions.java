package com.ubnori.game.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** 테스트에서 원하는 판 모양을 바로 만드는 도우미. 적지 않은 말은 입학 대기다. */
final class Positions {

    private Positions() {}

    /** 모(5)에서 지름길로 방을 지나 셋째 모서리(15)까지 온 발자취. */
    static final List<Integer> DIAGONAL_TO_15 = List.of(0, 1, 2, 3, 4, 5, 20, 21, 22, 23, 24, 15);

    /** 바깥 테두리로만 {@code node}(1~19)까지 온 발자취. */
    static List<Integer> outer(int node) {
        return IntStream.rangeClosed(0, node).boxed().toList();
    }

    static Piece on(int id, List<Integer> trail) {
        return new Piece(id, PieceState.ON_BOARD, trail);
    }

    /** 바깥 테두리의 {@code node}에 선 말. */
    static Piece at(int id, int node) {
        return on(id, outer(node));
    }

    static Piece flown(int id) {
        return new Piece(id, PieceState.FINISHED, List.of());
    }

    static Side side(Piece... placed) {
        List<Piece> pieces = new ArrayList<>(Side.initial().pieces());
        for (Piece piece : placed) {
            pieces.set(piece.id(), piece);
        }
        return new Side(pieces);
    }

    /** 자리 0이 쌓인 결과를 말에 쓸 차례인 게임. */
    static Game moving(Side zero, Side one, YutResult... pending) {
        return new Game(List.of(zero, one), 0, new Turn(List.of(pending), 0, 0), null);
    }
}
