package com.ubnori.game.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 한 편의 한 차례. 던지기 → (윷·모면 더 던짐) → 적립한 결과를 원하는 순서로 말에 나누어 이동의 흐름을 관리한다. 불변이라 던지거나 움직일 때마다 새 {@link
 * Turn}을 돌려준다.
 *
 * <h2>흐름</h2>
 *
 * <ol>
 *   <li>{@link Phase#THROW}: 던질 기회가 남아 있으면 던진다. 윷·모는 결과를 쌓고 던질 기회를 하나 더 준다.
 *   <li>{@link Phase#MOVE}: 던지기가 끝나면 쌓인 결과를 하나씩 골라 말에 쓴다. 이동 중에는 던지지 않는다.
 *   <li>쓴 결과가 다 떨어지면 {@link Phase#END}(차례 끝). 단, 상대 말을 잡아 얻은 <b>추가 던지기</b>가 있으면 쌓인 결과를 <b>모두 쓴
 *       뒤에</b> 다시 {@link Phase#THROW}로 돌아간다.
 * </ol>
 *
 * <h2>쓸 수 없는 결과는 버린다</h2>
 *
 * <p>판 위에 말이 하나도 없을 때의 빽도처럼 어느 말도 쓸 수 없는 결과는 차례를 막지 않도록 소멸한다.
 *
 * @param pending 쌓아 둔 던지기 결과(던진 순서)
 * @param throwsLeft 지금 던질 수 있는 횟수(처음 1, 윷·모가 나올 때마다 +1)
 * @param bonusThrows 쌓인 결과를 다 쓴 뒤 던질 추가 기회(상대 말을 잡을 때마다 +1)
 */
public record Turn(List<YutResult> pending, int throwsLeft, int bonusThrows) {

    /** 차례의 단계. */
    public enum Phase {
        THROW,
        MOVE,
        END
    }

    public Turn {
        pending = List.copyOf(pending);
        if (throwsLeft < 0 || bonusThrows < 0) {
            throw new IllegalArgumentException("던질 기회는 0 이상이다: " + throwsLeft + ", " + bonusThrows);
        }
    }

    /** 던질 기회 하나로 시작하는 차례. */
    public static Turn start() {
        return new Turn(List.of(), 1, 0);
    }

    public Phase phase() {
        if (throwsLeft > 0) {
            return Phase.THROW;
        }
        return pending.isEmpty() ? Phase.END : Phase.MOVE;
    }

    /**
     * 윷을 던진다.
     *
     * @param side 던지는 편(던지기가 끝났을 때 쓸 수 없는 결과를 버리는 데 필요하다)
     * @throws IllegalStateException 던질 차례가 아닐 때
     */
    public Thrown throwSticks(Thrower thrower, Side side) {
        if (phase() != Phase.THROW) {
            throw new IllegalStateException("지금은 던질 때가 아니다: " + phase());
        }
        YutResult result = thrower.throwSticks();
        List<YutResult> pending = new ArrayList<>(this.pending);
        pending.add(result);
        int left = throwsLeft - 1 + (result.grantsExtraThrow() ? 1 : 0);
        return new Thrown(new Turn(pending, left, bonusThrows).settled(side), result);
    }

    /** 잡기가 없는 이동. {@link #move(Side, YutResult, int, Predicate)} 참고. */
    public Moved move(Side side, YutResult result, int pieceId) {
        return move(side, result, pieceId, step -> false);
    }

    /**
     * 쌓인 결과 하나를 말에 쓴다.
     *
     * <p>이 이동이 상대 말을 잡았는지는 상대 편을 아는 쪽({@link Game})이 {@code captures}로 알려 준다. 잡았다면 추가 던지기를 먼저 더한
     * <b>뒤에</b> 차례를 정산한다. 정산한 다음에 더하면, 앞서 받은 추가 던지기가 먼저 열려 버려 같은 적립 묶음에서 두 번 잡았을 때 잡은 순서에 따라 흐름이
     * 달라진다.
     *
     * @param result 쌓인 결과 중 쓸 것(같은 결과가 여럿이면 하나만 쓴다)
     * @param captures 이 이동으로 상대 말을 잡는지. 잡으면 몇 개를 잡든 추가 던지기 한 번
     * @throws IllegalStateException 움직일 때가 아닐 때
     * @throws IllegalArgumentException 쌓이지 않은 결과이거나 그 말이 쓸 수 없는 결과일 때
     */
    public Moved move(Side side, YutResult result, int pieceId, Predicate<MoveStep> captures) {
        if (phase() != Phase.MOVE) {
            throw new IllegalStateException("지금은 움직일 때가 아니다: " + phase());
        }
        if (!pending.contains(result)) {
            throw new IllegalArgumentException("쌓인 결과에 없다: " + result + " " + pending);
        }
        Side.Moved moved = side.move(pieceId, result);
        List<YutResult> rest = new ArrayList<>(pending);
        rest.remove(result);
        int bonus = bonusThrows + (captures.test(moved.step()) ? 1 : 0);
        Turn next = new Turn(rest, throwsLeft, bonus).settled(moved.side());
        return new Moved(next, moved.side(), moved.step());
    }

    /**
     * 쓸 수 없는 결과를 버리고, 쌓인 결과를 다 썼다면 추가 던지기를 연다. 던지기 중에는 아무것도 건드리지 않는다(결과를 더 쌓는 중이고, 말의 위치는 던지기가 끝난
     * 뒤에만 의미가 있다).
     */
    private Turn settled(Side side) {
        if (throwsLeft > 0) {
            return this;
        }
        List<YutResult> usable = new ArrayList<>(pending);
        usable.removeIf(result -> !side.canUse(result));
        if (usable.isEmpty() && bonusThrows > 0) {
            return new Turn(List.of(), bonusThrows, 0);
        }
        return new Turn(usable, 0, bonusThrows);
    }

    /** 던진 결과와 던진 뒤의 차례. */
    public record Thrown(Turn turn, YutResult result) {}

    /** 움직인 뒤의 차례·편·이동 내용. */
    public record Moved(Turn turn, Side side, MoveStep step) {}
}
