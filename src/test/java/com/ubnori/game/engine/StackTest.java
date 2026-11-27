package com.ubnori.game.engine;

import static com.ubnori.game.engine.Positions.DIAGONAL_TO_15;
import static com.ubnori.game.engine.Positions.at;
import static com.ubnori.game.engine.Positions.on;
import static com.ubnori.game.engine.Positions.outer;
import static com.ubnori.game.engine.Positions.side;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 업기(스터디 그룹): 같은 칸의 같은 편 말은 한 묶음으로 함께 움직이고 함께 잡힌다. */
class StackTest {

    @Test
    void 자기_말이_있는_칸에_멈추면_업는다() {
        Side before = side(at(0, 3), at(1, 1));

        Side.Moved moved = before.move(1, YutResult.GAE);

        assertThat(moved.step().pieceIds()).containsExactly(1);
        assertThat(moved.step().stackedWith()).containsExactly(0);
        assertThat(moved.side().idsAt(3)).containsExactly(0, 1);
        assertThat(moved.side().stackOf(0)).containsExactly(0, 1);
        assertThat(moved.side().stackOf(1)).containsExactly(0, 1);
    }

    @Test
    void 자기_말을_지나치기만_하면_업지_않는다() {
        Side before = side(at(0, 3), at(1, 1));

        Side.Moved moved = before.move(1, YutResult.GEOL);

        assertThat(moved.step().stackedWith()).isEmpty();
        assertThat(moved.side().idsAt(3)).containsExactly(0);
        assertThat(moved.side().idsAt(4)).containsExactly(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void 업힌_말은_어느_말을_골라도_함께_움직인다(int chosen) {
        Side stacked = side(at(0, 3), at(1, 3));

        Side.Moved moved = stacked.move(chosen, YutResult.GAE);

        assertThat(moved.step().pieceIds()).containsExactly(0, 1);
        assertThat(moved.step().from()).isEqualTo(3);
        assertThat(moved.side().idsAt(5)).containsExactly(0, 1);
        assertThat(moved.side().idsAt(3)).isEmpty();
    }

    @Test
    void 묶음끼리도_업어_셋_이상이_된다() {
        Side before = side(at(0, 2), at(1, 2), at(2, 4));

        Side.Moved moved = before.move(0, YutResult.GAE);

        assertThat(moved.step().pieceIds()).containsExactly(0, 1);
        assertThat(moved.step().stackedWith()).containsExactly(2);
        assertThat(moved.side().idsAt(4)).containsExactly(0, 1, 2);
    }

    @Test
    void 입학_대기_말은_업힌_상태가_아니라_하나씩_오른다() {
        Side initial = Side.initial();

        assertThat(initial.stackOf(2)).containsExactly(2);
        Side.Moved moved = initial.move(2, YutResult.GAE);
        assertThat(moved.step().pieceIds()).containsExactly(2);
        assertThat(moved.side().idsAt(2)).containsExactly(2);
    }

    @Test
    void 입학하면서_자기_말을_업을_수_있다() {
        Side before = side(at(0, 3));

        Side.Moved moved = before.move(1, YutResult.GEOL);

        assertThat(moved.step().stackedWith()).containsExactly(0);
        assertThat(moved.side().idsAt(3)).containsExactly(0, 1);
    }

    @Test
    void 지름길로_온_말이_바깥으로_온_말을_업으면_빽도는_지름길로_되돌아간다() {
        // 0번은 바깥으로 15에, 1번은 지름길로 24에 있다. 1번이 도로 15에 와서 업는다.
        List<Integer> diagonalTo24 = DIAGONAL_TO_15.subList(0, DIAGONAL_TO_15.size() - 1);
        Side before = side(at(0, 15), on(1, diagonalTo24));

        Side stacked = before.move(1, YutResult.DO).side();
        assertThat(stacked.idsAt(15)).containsExactly(0, 1);

        Side backed = stacked.move(0, YutResult.BACK_DO).side();

        assertThat(backed.idsAt(24)).as("방금 와서 업은 말의 길").containsExactly(0, 1);
        assertThat(backed.idsAt(14)).isEmpty();
    }

    @Test
    void 바깥으로_온_말이_지름길로_온_말을_업으면_빽도는_바깥으로_되돌아간다() {
        Side before = side(on(0, DIAGONAL_TO_15), at(1, 14));

        Side stacked = before.move(1, YutResult.DO).side();
        Side backed = stacked.move(0, YutResult.BACK_DO).side();

        assertThat(backed.idsAt(14)).containsExactly(0, 1);
        assertThat(backed.idsAt(24)).isEmpty();
    }

    @Test
    void 빽도로_물러나다_자기_말을_만나도_업고_물러난_말의_길을_따른다() {
        Side before = side(at(0, 3), at(1, 4));

        Side.Moved moved = before.move(1, YutResult.BACK_DO);

        assertThat(moved.step().stackedWith()).containsExactly(0);
        assertThat(moved.side().idsAt(3)).containsExactly(0, 1);
        assertThat(moved.side().piece(0).trail()).isEqualTo(outer(3));
    }

    @Test
    void 빽도로_물러나_다른_길로_온_자기_말을_업어도_물러난_말의_길을_따른다() {
        // 0번은 지름길로 15에, 1번은 바깥으로 16에 있다. 1번이 빽도로 15에 물러나 업는다.
        Side before = side(on(0, DIAGONAL_TO_15), at(1, 16));

        Side stacked = before.move(1, YutResult.BACK_DO).side();
        assertThat(stacked.idsAt(15)).containsExactly(0, 1);
        Side backedAgain = stacked.move(0, YutResult.BACK_DO).side();

        assertThat(backedAgain.idsAt(14)).as("방금 와서 업은 1번이 온 바깥 길").containsExactly(0, 1);
        assertThat(backedAgain.idsAt(24)).isEmpty();
    }

    @Test
    void 첫_칸의_묶음이_빽도를_쓰면_모두_입학_대기로_돌아가_따로_떨어진다() {
        Side stacked = side(at(0, 1), at(1, 1));

        Side.Moved moved = stacked.move(1, YutResult.BACK_DO);

        assertThat(moved.step().pieceIds()).containsExactly(0, 1);
        assertThat(moved.step().returnedToWaiting()).isTrue();
        assertThat(moved.side().hasPieceOnBoard()).isFalse();
        assertThat(moved.side().stackOf(0)).containsExactly(0);
    }

    @Test
    void 업힌_말이_함께_날면_모두_완주한다() {
        Side stacked = side(at(0, 19), at(1, 19));

        Side.Moved moved = stacked.move(0, YutResult.DO);

        assertThat(moved.step().pieceIds()).containsExactly(0, 1);
        assertThat(moved.step().finished()).isTrue();
        assertThat(moved.side().finishedCount()).isEqualTo(2);
    }

    @Test
    void 잡히면_그_칸의_말이_모두_입학_대기로_돌아가고_다른_말은_그대로다() {
        Side before = side(at(0, 7), at(1, 7), at(2, 9));

        Side after = before.sendHomeFrom(7);

        assertThat(after.piece(0).state()).isEqualTo(PieceState.WAITING);
        assertThat(after.piece(1).state()).isEqualTo(PieceState.WAITING);
        assertThat(after.idsAt(9)).containsExactly(2);
    }

    @Test
    void 같은_칸의_말이_서로_다른_발자취를_가진_편은_만들_수_없다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> side(at(0, 15), on(1, DIAGONAL_TO_15)));
    }
}
