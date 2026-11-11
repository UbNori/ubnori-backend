package com.ubnori.game.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 말 4개의 이동: 입학, 판 위 이동, 날기, 빽도(입학 대기 복귀), 쓸 수 없는 이동. */
class SideTest {

    private static Side after(Side side, int pieceId, YutResult... results) {
        Side current = side;
        for (YutResult result : results) {
            current = current.move(pieceId, result).side();
        }
        return current;
    }

    @Test
    void 처음에는_말_4개가_모두_입학_대기다() {
        Side side = Side.initial();

        assertThat(side.pieces()).hasSize(4).allMatch(p -> p.state() == PieceState.WAITING);
        assertThat(side.hasPieceOnBoard()).isFalse();
        assertThat(side.finishedCount()).isZero();
    }

    @Test
    void 입학_대기_말은_던진_칸_수만큼_판에_오른다() {
        Side.Moved moved = Side.initial().move(0, YutResult.GEOL);

        Piece piece = moved.side().piece(0);
        assertThat(piece.state()).isEqualTo(PieceState.ON_BOARD);
        assertThat(piece.node()).isEqualTo(3);
        assertThat(piece.trail()).containsExactly(0, 1, 2, 3);
        assertThat(moved.step().from()).isZero();
        assertThat(moved.step().path()).containsExactly(1, 2, 3);
        assertThat(moved.step().to()).isEqualTo(3);
        assertThat(moved.side().piece(1).state()).isEqualTo(PieceState.WAITING);
        assertThat(moved.side().hasPieceOnBoard()).isTrue();
    }

    @Test
    void 말을_움직여도_원래_편은_바뀌지_않는다() {
        Side original = Side.initial();

        original.move(0, YutResult.MO);

        assertThat(original.piece(0).state()).isEqualTo(PieceState.WAITING);
    }

    @Test
    void 판_위의_말은_다음_결과로_이어서_간다() {
        Side side = after(Side.initial(), 0, YutResult.GAE, YutResult.GAE);

        assertThat(side.piece(0).node()).isEqualTo(4);
        assertThat(side.piece(0).trail()).containsExactly(0, 1, 2, 3, 4);
    }

    @Test
    void 모에_멈췄다_움직이면_지름길을_탄다() {
        Side side = after(Side.initial(), 0, YutResult.MO); // 5(모)에 멈춤

        Side.Moved next = side.move(0, YutResult.GAE);

        assertThat(next.step().path()).containsExactly(20, 21);
        assertThat(next.side().piece(0).node()).isEqualTo(21);
    }

    @Test
    void 참먹이에_닿거나_지나치면_날기로_판을_떠난다() {
        // 모 → 5(모에 멈춤), 모 → 지름길 24, 모 → 15~19로 19에 멈춤. 여기서 도면 참먹이에 닿아 날기
        Side onNineteen = after(Side.initial(), 0, YutResult.MO, YutResult.MO, YutResult.MO);
        assertThat(onNineteen.piece(0).node()).isEqualTo(19);

        Side.Moved flown = onNineteen.move(0, YutResult.DO);

        assertThat(flown.step().finished()).isTrue();
        assertThat(flown.step().to()).isNull();
        assertThat(flown.step().from()).isEqualTo(19);
        assertThat(flown.step().path()).isEmpty();
        assertThat(flown.side().piece(0).isFinished()).isTrue();
        assertThat(flown.side().piece(0).trail()).isEmpty();
        assertThat(flown.side().finishedCount()).isEqualTo(1);
        assertThat(flown.side().hasPieceOnBoard()).isFalse();
    }

    @Test
    void 남는_칸이_있어도_날기이고_지나친_칸은_버린다() {
        // 19에서 모(5칸): 도착점을 훌쩍 지나쳐도 날기
        Side onNineteen = after(Side.initial(), 0, YutResult.MO, YutResult.MO, YutResult.MO);

        Side.Moved flown = onNineteen.move(0, YutResult.MO);

        assertThat(flown.step().finished()).isTrue();
        assertThat(flown.side().piece(0).isFinished()).isTrue();
    }

    @Test
    void 날기를_마친_말은_더_움직일_수_없다() {
        Side side = Side.initial();
        while (!side.piece(0).isFinished()) {
            side = side.move(0, YutResult.MO).side();
        }
        Side finished = side;

        assertThat(finished.canUse(finished.piece(0), YutResult.DO)).isFalse();
        assertThatIllegalArgumentException().isThrownBy(() -> finished.move(0, YutResult.DO));
    }

    @Test
    void 빽도는_판_위의_말만_쓸_수_있다() {
        Side initial = Side.initial();

        assertThat(initial.canUse(YutResult.BACK_DO)).isFalse();
        assertThat(initial.canUse(initial.piece(0), YutResult.BACK_DO)).isFalse();
        assertThatIllegalArgumentException().isThrownBy(() -> initial.move(0, YutResult.BACK_DO));

        Side onBoard = after(initial, 0, YutResult.GEOL);
        assertThat(onBoard.canUse(YutResult.BACK_DO)).isTrue();
        assertThat(onBoard.canUse(onBoard.piece(0), YutResult.BACK_DO)).isTrue();
        assertThat(onBoard.canUse(onBoard.piece(1), YutResult.BACK_DO))
                .as("입학 대기 말은 못 쓴다")
                .isFalse();
    }

    @Test
    void 빽도는_한_칸_물러난다() {
        Side side = after(Side.initial(), 0, YutResult.GEOL); // 3

        Side.Moved moved = side.move(0, YutResult.BACK_DO);

        assertThat(moved.side().piece(0).node()).isEqualTo(2);
        assertThat(moved.step().from()).isEqualTo(3);
        assertThat(moved.step().path()).containsExactly(2);
        assertThat(moved.step().to()).isEqualTo(2);
        assertThat(moved.step().returnedToWaiting()).isFalse();
    }

    @Test
    void 첫_칸에서_빽도를_쓰면_입학_대기로_돌아가고_날기도_학년_상승도_아니다() {
        Side side = after(Side.initial(), 0, YutResult.DO); // 1

        Side.Moved moved = side.move(0, YutResult.BACK_DO);

        assertThat(moved.side().piece(0).state()).isEqualTo(PieceState.WAITING);
        assertThat(moved.side().piece(0).trail()).isEmpty();
        assertThat(moved.step().returnedToWaiting()).isTrue();
        assertThat(moved.step().finished()).isFalse();
        assertThat(moved.step().to()).isNull();
        assertThat(moved.side().finishedCount()).isZero();
    }

    @Test
    void 빽도는_온_길을_되짚는다_지름길로_온_말은_대각선으로_물러난다() {
        // 5(모)에 멈췄다가 5칸 → 24, 다시 도 → 15(셋째 모서리), 빽도 → 24(바깥의 14가 아니다)
        Side side = after(Side.initial(), 0, YutResult.MO, YutResult.MO, YutResult.DO);
        assertThat(side.piece(0).node()).isEqualTo(15);

        assertThat(side.move(0, YutResult.BACK_DO).side().piece(0).node()).isEqualTo(24);
    }

    @Test
    void 날지_않은_말_사이에서_결과를_쓸_수_있는지_묻는다() {
        Side side = Side.initial();
        for (YutResult result : YutResult.values()) {
            // 입학 대기 말뿐이면 앞으로 가는 결과만 쓸 수 있다
            assertThat(side.canUse(result)).isEqualTo(!result.isBack());
        }
    }

    @Test
    void 말_번호가_범위를_벗어나면_거절한다() {
        assertThatIllegalArgumentException().isThrownBy(() -> Side.initial().piece(4));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Side.initial().move(-1, YutResult.DO));
    }

    @Test
    void 편은_말_4개로_번호_순서여야_한다() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Side(List.of(Piece.waiting(0))));
        List<Piece> shuffled = new ArrayList<>(Side.initial().pieces());
        java.util.Collections.swap(shuffled, 0, 1);
        assertThatIllegalArgumentException().isThrownBy(() -> new Side(shuffled));
    }

    @Test
    void 말의_발자취는_판_위일_때만_있고_출발점으로_시작한다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Piece(0, PieceState.WAITING, List.of(0, 1)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Piece(0, PieceState.ON_BOARD, List.of()));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Piece(0, PieceState.ON_BOARD, List.of(1, 2)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Piece(0, PieceState.ON_BOARD, List.of(0, 0)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Piece(0, PieceState.FINISHED, List.of(0, 5)));
    }
}
