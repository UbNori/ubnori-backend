package com.ubnori.game.engine;

import com.ubnori.game.engine.GameRuleException.Reason;
import java.util.ArrayList;
import java.util.List;

/**
 * 1:1 윷놀이 한 판의 상태와 규칙. 불변이라 던지거나 움직이면 새 {@link Game}과 그때 일어난 {@link GameEvent}들을 돌려준다. 규칙에 어긋나면
 * {@link GameRuleException}을 던지고 아무것도 바뀌지 않는다.
 *
 * <ul>
 *   <li><b>잡기(휴학)</b>: 이동을 마친 칸에 상대 말이 있으면 모두 입학 대기로 돌아가고, 추가 던지기를 <b>한 번</b> 얻는다(어떤 결과로 잡았든, 몇 개를
 *       잡았든 한 번). 그냥 지나가는 것은 잡지 않는다. 추가 던지기는 쌓인 결과를 모두 쓴 뒤에 한다.
 *   <li><b>업기(스터디 그룹)</b>: {@link Side} 참고.
 *   <li><b>날기·학년</b>: 말이 하나 날 때마다 한 학년 오른다.
 *   <li><b>승리(졸업)</b>: 말 4개를 먼저 모두 낸 편이 이긴다. 그 순간 게임이 끝나고 남은 결과는 버린다.
 * </ul>
 *
 * @param sides 자리 0, 1의 말
 * @param currentSeat 지금 차례인 자리
 * @param turn 지금 차례의 던지기·이동 상태
 * @param winnerSeat 이긴 자리. 게임 중이면 {@code null}
 */
public record Game(List<Side> sides, int currentSeat, Turn turn, Integer winnerSeat) {

    /** 한 판의 인원. */
    public static final int SEATS = 2;

    public Game {
        sides = List.copyOf(sides);
        if (sides.size() != SEATS) {
            throw new IllegalArgumentException("한 판은 " + SEATS + "명이다: " + sides.size());
        }
        requireSeat(currentSeat);
        if (winnerSeat != null) {
            requireSeat(winnerSeat);
        }
        for (int node = 0; node < Board.NODE_COUNT; node += 1) {
            if (!sides.get(0).idsAt(node).isEmpty() && !sides.get(1).idsAt(node).isEmpty()) {
                throw new IllegalArgumentException("두 편의 말이 같은 칸에 있을 수 없다(잡혔어야 한다): " + node);
            }
        }
    }

    /**
     * 새 게임.
     *
     * @param firstSeat 먼저 던지는 자리(0 또는 1)
     */
    public static Game start(int firstSeat) {
        return new Game(List.of(Side.initial(), Side.initial()), firstSeat, Turn.start(), null);
    }

    public Side side(int seat) {
        requireSeat(seat);
        return sides.get(seat);
    }

    public boolean isOver() {
        return winnerSeat != null;
    }

    /** {@code seat}이 윷을 던진다. */
    public Update throwSticks(int seat, Thrower thrower) {
        requireTurnOf(seat);
        if (turn.phase() != Turn.Phase.THROW) {
            throw new GameRuleException(Reason.NOT_THROW_PHASE);
        }
        Turn.Thrown thrown = turn.throwSticks(thrower, side(seat));
        List<GameEvent> events = new ArrayList<>();
        events.add(new GameEvent.Thrown(seat, thrown.result(), thrown.turn()));
        return passTurnIfDone(new Game(sides, seat, thrown.turn(), null), events);
    }

    /**
     * {@code seat}이 쌓인 결과 하나를 말에 쓴다. 업힌 말이면 묶음 전체가 움직인다.
     *
     * @param pieceId 움직일 말(0~3)
     */
    public Update move(int seat, YutResult result, int pieceId) {
        requireTurnOf(seat);
        if (turn.phase() != Turn.Phase.MOVE) {
            throw new GameRuleException(Reason.NOT_MOVE_PHASE);
        }
        if (result == null || !turn.pending().contains(result)) {
            throw new GameRuleException(Reason.RESULT_NOT_PENDING);
        }
        Side mine = side(seat);
        if (pieceId < 0 || pieceId >= Side.PIECES || !mine.canUse(mine.piece(pieceId), result)) {
            throw new GameRuleException(Reason.PIECE_CANNOT_MOVE);
        }
        int other = 1 - seat;
        Side theirs = side(other);
        Turn.Moved moved =
                turn.move(
                        mine,
                        result,
                        pieceId,
                        step -> step.to() != null && !theirs.idsAt(step.to()).isEmpty());
        MoveStep step = moved.step();
        Turn next = moved.turn();
        List<Integer> captured = step.to() == null ? List.of() : theirs.idsAt(step.to());
        Side theirsAfter = captured.isEmpty() ? theirs : theirs.sendHomeFrom(step.to());

        List<GameEvent> events = new ArrayList<>();
        events.add(new GameEvent.Moved(seat, step, next));
        if (!captured.isEmpty()) {
            events.add(new GameEvent.Captured(seat, other, captured, step.to()));
        }
        if (step.finished()) {
            for (int count = mine.finishedCount() + 1;
                    count <= moved.side().finishedCount();
                    count += 1) {
                events.add(new GameEvent.GradeUp(seat, count));
            }
        }

        List<Side> nextSides = new ArrayList<>(sides);
        nextSides.set(seat, moved.side());
        nextSides.set(other, theirsAfter);
        if (moved.side().finishedCount() == Side.PIECES) {
            // 졸업: 바로 끝난다. 남은 결과와 추가 던지기는 버린다.
            events.add(new GameEvent.GameOver(seat, GameEvent.GameOver.Reason.COMPLETED));
            return new Update(new Game(nextSides, seat, new Turn(List.of(), 0, 0), seat), events);
        }
        return passTurnIfDone(new Game(nextSides, seat, next, null), events);
    }

    /**
     * 던지거나 말을 움직이는 자리가 쓸 수 있는 이동 하나(결과와 말).
     *
     * @param result 쌓인 결과 중 쓸 것
     * @param pieceId 움직일 말(업힌 묶음이면 그중 가장 작은 번호)
     */
    public record MoveChoice(YutResult result, int pieceId) {}

    /**
     * 시간이 다 됐을 때 서버가 대신 고르는 이동. 쌓인 결과 중 먼저 쌓인 것을 쓰고, 그 결과를 쓸 수 있는 말 중 도착까지 남은 칸이 가장 적은 말(같으면 번호가 작은
     * 말)을 고른다. 입학 대기 말은 출발점에서 센다.
     *
     * @throws GameRuleException 끝난 게임({@code GAME_OVER})이거나 이동 단계가 아닐 때({@code NOT_MOVE_PHASE})
     */
    public MoveChoice suggestMove() {
        if (isOver()) {
            throw new GameRuleException(Reason.GAME_OVER);
        }
        if (turn.phase() != Turn.Phase.MOVE) {
            throw new GameRuleException(Reason.NOT_MOVE_PHASE);
        }
        Side mine = side(currentSeat);
        for (YutResult result : turn.pending()) {
            Piece best = null;
            int bestLeft = Integer.MAX_VALUE;
            for (Piece piece : mine.pieces()) {
                if (!mine.canUse(piece, result)) {
                    continue;
                }
                int from = piece.isOnBoard() ? piece.node() : Board.START;
                int left = Board.route(from).size() + 1;
                if (left < bestLeft) {
                    best = piece;
                    bestLeft = left;
                }
            }
            if (best != null) {
                return new MoveChoice(result, best.id());
            }
        }
        // 쓸 수 없는 결과는 던질 때 이미 버려지므로 여기에 오지 않는다.
        throw new GameRuleException(Reason.NOT_MOVE_PHASE);
    }

    /**
     * {@code loserSeat}이 기권패 한다. 차례와 상관없이 할 수 있고, 상대가 이긴다.
     *
     * @param reason {@code IDLE_FORFEIT} 또는 {@code ABSENT_FORFEIT}
     * @throws IllegalArgumentException 이유가 졸업({@code COMPLETED})이거나 없는 자리일 때
     * @throws GameRuleException 이미 끝난 게임일 때({@code GAME_OVER})
     */
    public Update forfeit(int loserSeat, GameEvent.GameOver.Reason reason) {
        requireSeat(loserSeat);
        if (reason == GameEvent.GameOver.Reason.COMPLETED) {
            throw new IllegalArgumentException("졸업은 기권 이유가 아니다");
        }
        if (isOver()) {
            throw new GameRuleException(Reason.GAME_OVER);
        }
        int winner = 1 - loserSeat;
        return new Update(
                new Game(sides, currentSeat, new Turn(List.of(), 0, 0), winner),
                List.of(new GameEvent.GameOver(winner, reason)));
    }

    /** 차례가 끝났으면 상대에게 넘긴다. */
    private static Update passTurnIfDone(Game game, List<GameEvent> events) {
        if (game.turn.phase() != Turn.Phase.END) {
            return new Update(game, events);
        }
        int next = 1 - game.currentSeat;
        events.add(new GameEvent.TurnChanged(next));
        return new Update(new Game(game.sides, next, Turn.start(), null), events);
    }

    private void requireTurnOf(int seat) {
        if (isOver()) {
            throw new GameRuleException(Reason.GAME_OVER);
        }
        if (seat != currentSeat) {
            throw new GameRuleException(Reason.NOT_YOUR_TURN);
        }
    }

    private static void requireSeat(int seat) {
        if (seat < 0 || seat >= SEATS) {
            throw new IllegalArgumentException("없는 자리다: " + seat);
        }
    }

    /** 행동 뒤의 게임과 그때 일어난 일(일어난 순서대로). */
    public record Update(Game game, List<GameEvent> events) {

        public Update {
            events = List.copyOf(events);
        }
    }
}
