package com.ubnori.game.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 한 차례의 흐름: 던지기, 윷·모 적립, 쌓인 결과를 말에 나누기, 쓸 수 없는 결과 소멸, 추가 던지기. */
class TurnTest {

    /** 정해 둔 결과를 차례로 돌려주는 던지기. 다 쓰면 실패한다(예상보다 많이 던지는 것을 잡는다). */
    private static Thrower scripted(YutResult... results) {
        Deque<YutResult> queue = new ArrayDeque<>(List.of(results));
        return () -> {
            YutResult next = queue.poll();
            if (next == null) {
                throw new AssertionError("준비한 결과보다 더 던졌다");
            }
            return next;
        };
    }

    private static Turn.Thrown throwOnce(Turn turn, Side side, YutResult result) {
        return turn.throwSticks(scripted(result), side);
    }

    @Test
    void 처음에는_던질_차례다() {
        Turn turn = Turn.start();

        assertThat(turn.phase()).isEqualTo(Turn.Phase.THROW);
        assertThat(turn.pending()).isEmpty();
        assertThat(turn.throwsLeft()).isEqualTo(1);
    }

    @Test
    void 도_개_걸은_한_번만_던지고_바로_움직일_차례가_된다() {
        for (YutResult result : List.of(YutResult.DO, YutResult.GAE, YutResult.GEOL)) {
            Turn.Thrown thrown = throwOnce(Turn.start(), Side.initial(), result);

            assertThat(thrown.result()).isEqualTo(result);
            assertThat(thrown.turn().phase()).as(result.name()).isEqualTo(Turn.Phase.MOVE);
            assertThat(thrown.turn().pending()).containsExactly(result);
        }
    }

    @Test
    void 윷과_모는_한_번_더_던지고_결과를_쌓는다() {
        Side side = Side.initial();
        Turn turn = throwOnce(Turn.start(), side, YutResult.YUT).turn();
        assertThat(turn.phase()).isEqualTo(Turn.Phase.THROW);
        assertThat(turn.throwsLeft()).isEqualTo(1);

        turn = throwOnce(turn, side, YutResult.MO).turn();
        assertThat(turn.phase()).isEqualTo(Turn.Phase.THROW);

        turn = throwOnce(turn, side, YutResult.GEOL).turn();
        assertThat(turn.phase()).isEqualTo(Turn.Phase.MOVE);
        assertThat(turn.pending()).containsExactly(YutResult.YUT, YutResult.MO, YutResult.GEOL);
    }

    @Test
    void 던지기_중에는_말을_움직일_수_없다() {
        Side side = Side.initial();
        Turn turn = throwOnce(Turn.start(), side, YutResult.YUT).turn();

        assertThatIllegalStateException().isThrownBy(() -> turn.move(side, YutResult.YUT, 0));
    }

    @Test
    void 움직일_때는_던질_수_없다() {
        Side side = Side.initial();
        Turn turn = throwOnce(Turn.start(), side, YutResult.DO).turn();

        assertThatIllegalStateException()
                .isThrownBy(() -> turn.throwSticks(scripted(YutResult.DO), side));
    }

    @Test
    void 쌓인_결과를_원하는_순서로_원하는_말에_쓴다() {
        Side side = Side.initial();
        Turn turn = Turn.start();
        Thrower thrower = scripted(YutResult.YUT, YutResult.GAE);
        turn = turn.throwSticks(thrower, side).turn();
        turn = turn.throwSticks(thrower, side).turn();
        assertThat(turn.pending()).containsExactly(YutResult.YUT, YutResult.GAE);

        // 나중에 쌓인 개(2칸)를 먼저, 말 1번에 쓴다
        Turn.Moved first = turn.move(side, YutResult.GAE, 1);
        assertThat(first.side().piece(1).node()).isEqualTo(2);
        assertThat(first.turn().pending()).containsExactly(YutResult.YUT);
        assertThat(first.turn().phase()).isEqualTo(Turn.Phase.MOVE);

        // 이어서 윷(4칸)을 다른 말(0번)에
        Turn.Moved second = first.turn().move(first.side(), YutResult.YUT, 0);
        assertThat(second.side().piece(0).node()).isEqualTo(4);
        assertThat(second.turn().phase()).isEqualTo(Turn.Phase.END);
        assertThat(second.step().pieceIds()).containsExactly(0);
        assertThat(second.step().result()).isEqualTo(YutResult.YUT);
    }

    @Test
    void 같은_결과가_여럿이면_하나씩_쓴다() {
        Side side = Side.initial();
        Thrower thrower = scripted(YutResult.MO, YutResult.MO, YutResult.DO);
        Turn turn = Turn.start();
        for (int i = 0; i < 3; i += 1) {
            turn = turn.throwSticks(thrower, side).turn();
        }

        Turn.Moved moved = turn.move(side, YutResult.MO, 0);

        assertThat(moved.turn().pending()).containsExactly(YutResult.MO, YutResult.DO);
    }

    @Test
    void 쌓이지_않은_결과나_쓸_수_없는_말은_거절한다() {
        Side side = Side.initial();
        Turn turn = throwOnce(Turn.start(), side, YutResult.DO).turn();

        assertThatIllegalArgumentException().isThrownBy(() -> turn.move(side, YutResult.MO, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> turn.move(side, YutResult.DO, 7));
    }

    @Test
    void 판_위에_말이_없으면_빽도는_소멸하고_차례가_끝난다() {
        Turn.Thrown thrown = throwOnce(Turn.start(), Side.initial(), YutResult.BACK_DO);

        assertThat(thrown.result()).isEqualTo(YutResult.BACK_DO);
        assertThat(thrown.turn().pending()).isEmpty();
        assertThat(thrown.turn().phase()).isEqualTo(Turn.Phase.END);
    }

    @Test
    void 쓸_수_없는_빽도만_버리고_다른_결과는_그대로_둔다() {
        Side side = Side.initial();
        Thrower thrower = scripted(YutResult.MO, YutResult.BACK_DO, YutResult.GAE);
        Turn turn = Turn.start();
        for (int i = 0; i < 2; i += 1) { // 모(한 번 더), 빽도
            turn = turn.throwSticks(thrower, side).turn();
        }
        assertThat(turn.phase()).isEqualTo(Turn.Phase.MOVE);
        // 던지기가 끝난 시점(말이 아무도 판 위에 없음)에 빽도가 버려진다
        assertThat(turn.pending()).containsExactly(YutResult.MO);
    }

    @Test
    void 판_위에_말이_있으면_빽도도_쌓아_쓸_수_있다() {
        Side side = Side.initial().move(0, YutResult.GEOL).side();
        Turn turn = throwOnce(Turn.start(), side, YutResult.BACK_DO).turn();

        assertThat(turn.phase()).isEqualTo(Turn.Phase.MOVE);
        Turn.Moved moved = turn.move(side, YutResult.BACK_DO, 0);
        assertThat(moved.side().piece(0).node()).isEqualTo(2);
        assertThat(moved.turn().phase()).isEqualTo(Turn.Phase.END);
    }

    @Test
    void 이동으로_말이_모두_입학_대기가_되면_남은_빽도는_소멸한다() {
        // 말 0번이 첫 칸(1)에 있고, 모·빽도·빽도가 쌓였다. 빽도로 입학 대기가 되면 남은 빽도는 쓸 곳이 없다.
        Side side = Side.initial().move(0, YutResult.DO).side();
        Turn turn = new Turn(List.of(YutResult.BACK_DO, YutResult.BACK_DO), 0, 0);

        Turn.Moved moved = turn.move(side, YutResult.BACK_DO, 0);

        assertThat(moved.side().hasPieceOnBoard()).isFalse();
        assertThat(moved.turn().pending()).isEmpty();
        assertThat(moved.turn().phase()).isEqualTo(Turn.Phase.END);
    }

    @Test
    void 추가_던지기는_쌓인_결과를_다_쓴_뒤에_열린다() {
        Side side = Side.initial();
        Turn turn = new Turn(List.of(YutResult.DO, YutResult.GAE), 0, 1);
        assertThat(turn.bonusThrows()).isEqualTo(1);
        assertThat(turn.phase()).isEqualTo(Turn.Phase.MOVE);

        Turn.Moved first = turn.move(side, YutResult.DO, 0);
        assertThat(first.turn().phase()).as("아직 개가 남았다").isEqualTo(Turn.Phase.MOVE);
        assertThat(first.turn().throwsLeft()).isZero();

        Turn.Moved second = first.turn().move(first.side(), YutResult.GAE, 0);
        assertThat(second.turn().phase()).as("다 쓰자 추가 던지기").isEqualTo(Turn.Phase.THROW);
        assertThat(second.turn().throwsLeft()).isEqualTo(1);
        assertThat(second.turn().bonusThrows()).isZero();
    }

    @Test
    void 추가_던지기가_여럿_쌓이면_다_쓴_뒤_그만큼_던진다() {
        Turn turn = new Turn(List.of(YutResult.DO), 0, 2);

        Turn.Moved moved = turn.move(Side.initial(), YutResult.DO, 0);

        assertThat(moved.turn().phase()).isEqualTo(Turn.Phase.THROW);
        assertThat(moved.turn().throwsLeft()).isEqualTo(2);
    }

    @Test
    void 추가_던지기_뒤에_던진_결과도_같은_규칙으로_쌓인다() {
        Side side = Side.initial();
        Turn turn = new Turn(List.of(), 1, 0); // 추가 던지기가 열린 상태

        Turn.Thrown thrown = turn.throwSticks(scripted(YutResult.MO), side);

        assertThat(thrown.turn().phase()).as("모는 한 번 더").isEqualTo(Turn.Phase.THROW);
    }

    @Test
    void 쓸_수_없는_결과만_남고_추가_던지기가_있으면_바로_던지기로_간다() {
        // 던지기가 끝났을 때 빽도뿐인데 쓸 말이 없고, 추가 던지기가 있다
        Turn turn = new Turn(List.of(), 1, 1);

        Turn after = turn.throwSticks(scripted(YutResult.BACK_DO), Side.initial()).turn();

        assertThat(after.pending()).isEmpty();
        assertThat(after.phase()).isEqualTo(Turn.Phase.THROW);
        assertThat(after.throwsLeft()).isEqualTo(1);
    }

    @Test
    void 마지막_결과로_잡으면_바로_던지기가_열린다() {
        Turn turn = new Turn(List.of(YutResult.DO), 0, 0);

        Turn.Moved moved = turn.move(Side.initial(), YutResult.DO, 0, step -> true);

        assertThat(moved.turn().phase()).isEqualTo(Turn.Phase.THROW);
        assertThat(moved.turn().throwsLeft()).isEqualTo(1);
        assertThat(moved.turn().bonusThrows()).isZero();
    }

    @Test
    void 두_번_잡고_두_번째가_마지막_결과여도_두_번을_함께_던진다() {
        // 첫 잡기의 보너스가 먼저 열려 버리면 던지고-쓰고-던지기가 되어 잡은 순서에 따라 흐름이 달라진다
        Turn turn = new Turn(List.of(YutResult.DO, YutResult.GAE), 0, 0);

        Turn.Moved first = turn.move(Side.initial(), YutResult.DO, 0, step -> true);
        Turn.Moved second = first.turn().move(first.side(), YutResult.GAE, 0, step -> true);

        assertThat(second.turn().throwsLeft()).isEqualTo(2);
        assertThat(second.turn().bonusThrows()).isZero();
    }

    @Test
    void 던질_기회가_음수이면_거절한다() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Turn(List.of(), -1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Turn(List.of(), 0, -1));
    }

    @Test
    void 이전_차례_객체는_던지거나_움직여도_바뀌지_않는다() {
        Side side = Side.initial();
        Turn start = Turn.start();

        throwOnce(start, side, YutResult.DO);

        assertThat(start.phase()).isEqualTo(Turn.Phase.THROW);
        assertThat(start.pending()).isEmpty();
    }

    @Test
    void 한_차례를_끝까지_진행하는_시나리오() {
        // 윷(한 번 더) → 걸 → 윷·걸을 쌓아 두고, 걸로 말 0을 입학시키고 윷으로 이어서 보낸다
        Side side = Side.initial();
        Thrower thrower = scripted(YutResult.YUT, YutResult.GEOL);
        Turn turn = Turn.start();
        turn = turn.throwSticks(thrower, side).turn();
        turn = turn.throwSticks(thrower, side).turn();
        assertThat(turn.phase()).isEqualTo(Turn.Phase.MOVE);

        Turn.Moved a = turn.move(side, YutResult.GEOL, 0); // 3
        Turn.Moved b = a.turn().move(a.side(), YutResult.YUT, 0); // 3 + 4 = 7

        assertThat(b.side().piece(0).node()).isEqualTo(7);
        assertThat(b.side().piece(0).trail()).containsExactly(0, 1, 2, 3, 4, 5, 6, 7);
        assertThat(b.turn().phase()).isEqualTo(Turn.Phase.END);
    }
}
