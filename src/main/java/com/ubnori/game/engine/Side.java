package com.ubnori.game.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * 한 편(플레이어)의 말 4개. 불변이라 말을 움직이면 새 {@link Side}를 돌려준다.
 *
 * <p>잡기·업기·승리는 두 편을 함께 보는 규칙이라 이 클래스가 아니라 다음 단계(#23)에서 다룬다.
 */
public record Side(List<Piece> pieces) {

    /** 말 수. */
    public static final int PIECES = 4;

    public Side {
        pieces = List.copyOf(pieces);
        if (pieces.size() != PIECES) {
            throw new IllegalArgumentException("말은 " + PIECES + "개다: " + pieces.size());
        }
        for (int i = 0; i < PIECES; i += 1) {
            if (pieces.get(i).id() != i) {
                throw new IllegalArgumentException("말 번호는 0부터 차례로여야 한다: " + pieces);
            }
        }
    }

    /** 말 4개가 모두 입학 대기 중인 시작 상태. */
    public static Side initial() {
        List<Piece> pieces = new ArrayList<>();
        for (int id = 0; id < PIECES; id += 1) {
            pieces.add(Piece.waiting(id));
        }
        return new Side(pieces);
    }

    public Piece piece(int id) {
        if (id < 0 || id >= PIECES) {
            throw new IllegalArgumentException("없는 말이다: " + id);
        }
        return pieces.get(id);
    }

    public boolean hasPieceOnBoard() {
        return pieces.stream().anyMatch(Piece::isOnBoard);
    }

    /** 날기를 마친(졸업한) 말 수. 4개가 되면 승리다. */
    public int finishedCount() {
        return (int) pieces.stream().filter(Piece::isFinished).count();
    }

    /** 이 던지기 결과를 쓸 수 있는 말이 있는지. 앞으로 가는 결과는 날지 않은 말이면 되고, 빽도는 판 위의 말만 쓸 수 있다. */
    public boolean canUse(YutResult result) {
        return pieces.stream().anyMatch(piece -> canUse(piece, result));
    }

    /** 이 말이 이 결과를 쓸 수 있는지. */
    public boolean canUse(Piece piece, YutResult result) {
        if (piece.isFinished()) {
            return false;
        }
        return !result.isBack() || piece.isOnBoard();
    }

    /**
     * 말 하나를 던지기 결과만큼 움직인다.
     *
     * @throws IllegalArgumentException 이 말이 이 결과를 쓸 수 없을 때(날기를 마친 말, 입학 대기 말의 빽도)
     */
    public Moved move(int pieceId, YutResult result) {
        Piece piece = piece(pieceId);
        if (!canUse(piece, result)) {
            throw new IllegalArgumentException("이 말은 " + result + "를 쓸 수 없다: " + piece);
        }
        Piece moved;
        MoveStep step;
        if (result.isBack()) {
            int from = piece.node();
            Back back = Board.back(piece.trail());
            if (back.toWaiting()) {
                moved = Piece.waiting(pieceId);
                step = new MoveStep(pieceId, result, from, List.of(Board.START), null, false, true);
            } else {
                moved = new Piece(pieceId, PieceState.ON_BOARD, back.trail());
                step =
                        new MoveStep(
                                pieceId,
                                result,
                                from,
                                List.of(back.destination()),
                                back.destination(),
                                false,
                                false);
            }
        } else {
            boolean entering = !piece.isOnBoard();
            int from = entering ? Board.START : piece.node();
            List<Integer> trail = entering ? Board.waitingTrail() : piece.trail();
            Advance advance = Board.forward(from, result.steps());
            if (advance.finished()) {
                moved = new Piece(pieceId, PieceState.FINISHED, List.of());
                step = new MoveStep(pieceId, result, from, advance.nodes(), null, true, false);
            } else {
                moved = new Piece(pieceId, PieceState.ON_BOARD, Board.extend(trail, advance));
                step =
                        new MoveStep(
                                pieceId,
                                result,
                                from,
                                advance.nodes(),
                                advance.destination(),
                                false,
                                false);
            }
        }
        List<Piece> next = new ArrayList<>(pieces);
        next.set(pieceId, moved);
        return new Moved(new Side(next), step);
    }

    /** 말을 움직인 뒤의 편과 이동 내용. */
    public record Moved(Side side, MoveStep step) {}
}
