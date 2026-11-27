package com.ubnori.game.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * 한 편(플레이어)의 말 4개. 불변이라 말을 움직이면 새 {@link Side}를 돌려준다.
 *
 * <h2>업기(스터디 그룹)</h2>
 *
 * <p>같은 칸에 선 같은 편 말은 <b>업힌 한 묶음</b>이다. 묶음은 나눌 수 없고, 그중 하나를 움직이면 모두 함께 움직이며, 잡힐 때도 함께 잡힌다. 따로 묶음을
 * 기억하지 않고 "같은 칸 = 한 묶음"으로 정한다. 그래서 <b>같은 칸의 말은 발자취도 같아야 한다</b>(함께 빽도를 써야 하므로). 서로 다른 길로 온 말이 업히면
 * <b>방금 와서 업은 말의 발자취</b>를 모두가 따른다.
 *
 * <p>상대 말을 잡는 것과 승리는 두 편을 함께 보는 규칙이라 {@link Game}이 다룬다.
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
        Map<Integer, List<Integer>> trailByNode = new HashMap<>();
        for (Piece piece : pieces) {
            if (!piece.isOnBoard()) {
                continue;
            }
            List<Integer> other = trailByNode.putIfAbsent(piece.node(), piece.trail());
            if (other != null && !other.equals(piece.trail())) {
                throw new IllegalArgumentException("같은 칸에 업힌 말은 발자취가 같아야 한다: " + pieces);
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

    /** 이 칸에 서 있는 말 번호(작은 번호부터). 둘 이상이면 업힌 묶음이다. */
    public List<Integer> idsAt(int node) {
        return pieces.stream()
                .filter(piece -> piece.isOnBoard() && piece.node() == node)
                .map(Piece::id)
                .toList();
    }

    /** 이 말과 함께 움직이는 말 번호(자신 포함). 판 위에서 업혀 있으면 묶음 전체, 아니면 자신 하나다. */
    public List<Integer> stackOf(int pieceId) {
        Piece piece = piece(pieceId);
        return piece.isOnBoard() ? idsAt(piece.node()) : List.of(pieceId);
    }

    /** 이 칸의 말을 모두 입학 대기로 돌려보낸 편(상대에게 잡혔을 때). */
    public Side sendHomeFrom(int node) {
        return replace(idsAt(node), Piece::waiting);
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
     * 말을 던지기 결과만큼 움직인다. 업혀 있는 말이면 묶음 전체가 함께 움직이고, 도착한 칸에 같은 편 말이 있으면 업는다.
     *
     * @param pieceId 움직일 말(업힌 묶음이면 그중 아무 말)
     * @throws IllegalArgumentException 이 말이 이 결과를 쓸 수 없을 때(날기를 마친 말, 입학 대기 말의 빽도)
     */
    public Moved move(int pieceId, YutResult result) {
        Piece piece = piece(pieceId);
        if (!canUse(piece, result)) {
            throw new IllegalArgumentException("이 말은 " + result + "를 쓸 수 없다: " + piece);
        }
        List<Integer> movers = stackOf(pieceId);
        int from = piece.isOnBoard() ? piece.node() : Board.START;
        if (result.isBack()) {
            Back back = Board.back(piece.trail());
            if (back.toWaiting()) {
                MoveStep step =
                        new MoveStep(
                                movers,
                                result,
                                from,
                                List.of(Board.START),
                                null,
                                false,
                                true,
                                List.of());
                return new Moved(replace(movers, Piece::waiting), step);
            }
            return arrive(movers, result, from, List.of(back.destination()), back.trail());
        }
        List<Integer> trail = piece.isOnBoard() ? piece.trail() : Board.waitingTrail();
        Advance advance = Board.forward(from, result.steps());
        if (advance.finished()) {
            MoveStep step =
                    new MoveStep(
                            movers, result, from, advance.nodes(), null, true, false, List.of());
            return new Moved(
                    replace(movers, id -> new Piece(id, PieceState.FINISHED, List.of())), step);
        }
        return arrive(movers, result, from, advance.nodes(), Board.extend(trail, advance));
    }

    /** 묶음이 판 위의 칸에 도착한다. 그 칸의 같은 편 말을 업고, 모두 방금 온 말의 발자취를 따른다. */
    private Moved arrive(
            List<Integer> movers,
            YutResult result,
            int from,
            List<Integer> path,
            List<Integer> trail) {
        int destination = trail.getLast();
        List<Integer> stackedWith = idsAt(destination);
        List<Integer> group = new ArrayList<>(movers);
        group.addAll(stackedWith);
        MoveStep step =
                new MoveStep(movers, result, from, path, destination, false, false, stackedWith);
        return new Moved(replace(group, id -> new Piece(id, PieceState.ON_BOARD, trail)), step);
    }

    private Side replace(List<Integer> ids, IntFunction<Piece> replacement) {
        List<Piece> next = new ArrayList<>(pieces);
        ids.forEach(id -> next.set(id, replacement.apply(id)));
        return new Side(next);
    }

    /** 말을 움직인 뒤의 편과 이동 내용. */
    public record Moved(Side side, MoveStep step) {}
}
