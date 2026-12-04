package com.ubnori.game.engine;

import static com.ubnori.game.engine.Positions.at;
import static com.ubnori.game.engine.Positions.flown;
import static com.ubnori.game.engine.Positions.moving;
import static com.ubnori.game.engine.Positions.on;
import static com.ubnori.game.engine.Positions.side;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.ubnori.game.engine.GameEvent.Captured;
import com.ubnori.game.engine.GameEvent.GameOver;
import com.ubnori.game.engine.GameEvent.GradeUp;
import com.ubnori.game.engine.GameEvent.Moved;
import com.ubnori.game.engine.GameEvent.Thrown;
import com.ubnori.game.engine.GameEvent.TurnChanged;
import com.ubnori.game.engine.GameRuleException.Reason;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** 두 편이 함께 보는 규칙: 차례, 잡기, 학년 진급, 승리, 잘못된 요청. */
class GameTest {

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

    private static void rejected(ThrowingCallable call, Reason reason) {
        assertThatExceptionOfType(GameRuleException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Nested
    class 차례 {

        @ParameterizedTest
        @CsvSource({"0", "1"})
        void 새_게임은_정한_자리가_먼저_던진다(int first) {
            Game game = Game.start(first);

            assertThat(game.currentSeat()).isEqualTo(first);
            assertThat(game.turn().phase()).isEqualTo(Turn.Phase.THROW);
            assertThat(game.isOver()).isFalse();
            assertThat(game.side(0)).isEqualTo(Side.initial());
            assertThat(game.side(1)).isEqualTo(Side.initial());
        }

        @Test
        void 쌓인_결과를_다_쓰면_상대에게_넘어간다() {
            Game.Update thrown = Game.start(0).throwSticks(0, scripted(YutResult.GEOL));
            assertThat(thrown.events())
                    .containsExactly(new Thrown(0, YutResult.GEOL, thrown.game().turn()));
            assertThat(thrown.game().currentSeat()).isZero();

            Game.Update moved = thrown.game().move(0, YutResult.GEOL, 0);

            assertThat(moved.events()).hasSize(2);
            assertThat(moved.events().getFirst()).isInstanceOf(Moved.class);
            assertThat(moved.events().getLast()).isEqualTo(new TurnChanged(1));
            assertThat(moved.game().currentSeat()).isEqualTo(1);
            assertThat(moved.game().turn()).isEqualTo(Turn.start());
            assertThat(moved.game().side(0).idsAt(3)).containsExactly(0);
        }

        @Test
        void 윷이_나오면_같은_자리가_더_던진다() {
            Game.Update thrown = Game.start(1).throwSticks(1, scripted(YutResult.YUT));

            assertThat(thrown.game().currentSeat()).isEqualTo(1);
            assertThat(thrown.game().turn().phase()).isEqualTo(Turn.Phase.THROW);
        }

        @Test
        void 첫_던지기가_쓸_수_없는_빽도면_바로_상대_차례다() {
            Game.Update thrown = Game.start(0).throwSticks(0, scripted(YutResult.BACK_DO));

            assertThat(thrown.events()).hasSize(2);
            assertThat(thrown.events().getFirst())
                    .isInstanceOfSatisfying(
                            Thrown.class,
                            e -> {
                                assertThat(e.result()).isEqualTo(YutResult.BACK_DO);
                                assertThat(e.turn().pending()).as("버려진 빽도").isEmpty();
                            });
            assertThat(thrown.events().getLast()).isEqualTo(new TurnChanged(1));
            assertThat(thrown.game().currentSeat()).isEqualTo(1);
        }

        @Test
        void 이전_게임_객체는_바뀌지_않는다() {
            Game start = Game.start(0);

            start.throwSticks(0, scripted(YutResult.DO)).game().move(0, YutResult.DO, 0);

            assertThat(start).isEqualTo(Game.start(0));
        }
    }

    @Nested
    class 잡기 {

        @Test
        void 상대_말이_있는_칸에_멈추면_잡고_한_번_더_던진다() {
            Game game = moving(side(at(0, 2)), side(at(0, 3)), YutResult.DO);

            Game.Update update = game.move(0, YutResult.DO, 0);

            assertThat(update.events())
                    .containsExactly(update.events().getFirst(), new Captured(0, 1, List.of(0), 3));
            assertThat(update.game().side(1).piece(0).state()).isEqualTo(PieceState.WAITING);
            assertThat(update.game().side(1).piece(0).trail()).isEmpty();
            assertThat(update.game().side(0).idsAt(3)).containsExactly(0);
            assertThat(update.game().currentSeat()).as("차례가 안 넘어간다").isZero();
            assertThat(update.game().turn().phase()).isEqualTo(Turn.Phase.THROW);
            assertThat(update.game().turn().throwsLeft()).isEqualTo(1);
            assertThat(update.events().getFirst())
                    .isInstanceOfSatisfying(
                            Moved.class,
                            e ->
                                    assertThat(e.turn())
                                            .as("이동 사건에도 보너스가 반영된 차례가 담긴다")
                                            .isEqualTo(update.game().turn()));
        }

        @Test
        void 추가_던지기는_남은_결과를_다_쓴_뒤에_한다() {
            Game game = moving(side(at(0, 2)), side(at(0, 3)), YutResult.DO, YutResult.GAE);

            Game afterCapture = game.move(0, YutResult.DO, 0).game();
            assertThat(afterCapture.turn().phase()).isEqualTo(Turn.Phase.MOVE);
            assertThat(afterCapture.turn().bonusThrows()).isEqualTo(1);

            Game afterRest = afterCapture.move(0, YutResult.GAE, 0).game();
            assertThat(afterRest.currentSeat()).isZero();
            assertThat(afterRest.turn().phase()).isEqualTo(Turn.Phase.THROW);
            assertThat(afterRest.turn().throwsLeft()).isEqualTo(1);
        }

        @ParameterizedTest
        @EnumSource(
                value = YutResult.class,
                names = {"YUT", "MO"})
        void 윷_모로_잡아도_추가_던지기는_정확히_한_번이다(YutResult big) {
            Game game = moving(side(at(0, 1)), side(at(0, 1 + big.steps())), big);

            Game after = game.move(0, big, 0).game();

            assertThat(after.turn().throwsLeft()).isEqualTo(1);
            assertThat(after.turn().bonusThrows()).isZero();
        }

        @Test
        void 업힌_말_여럿을_한_번에_잡아도_추가_던지기는_한_번이다() {
            Game game = moving(side(at(0, 2)), side(at(0, 3), at(1, 3), at(2, 3)), YutResult.DO);

            Game.Update update = game.move(0, YutResult.DO, 0);

            assertThat(update.events()).contains(new Captured(0, 1, List.of(0, 1, 2), 3));
            assertThat(update.game().side(1).hasPieceOnBoard()).isFalse();
            assertThat(update.game().turn().throwsLeft()).isEqualTo(1);
            assertThat(update.game().turn().bonusThrows()).isZero();
        }

        @Test
        void 두_번_잡으면_두_번_더_던진다() {
            Game game =
                    moving(side(at(0, 2)), side(at(0, 3), at(1, 5)), YutResult.DO, YutResult.GAE);

            Game after = game.move(0, YutResult.DO, 0).game().move(0, YutResult.GAE, 0).game();

            assertThat(after.turn().throwsLeft()).isEqualTo(2);
            assertThat(after.side(1).hasPieceOnBoard()).isFalse();
        }

        @Test
        void 상대_말을_지나치기만_하면_잡지_않는다() {
            Game game = moving(side(at(0, 1)), side(at(0, 3)), YutResult.GEOL);

            Game.Update update = game.move(0, YutResult.GEOL, 0);

            assertThat(update.events()).noneMatch(Captured.class::isInstance);
            assertThat(update.game().side(1).idsAt(3)).containsExactly(0);
            assertThat(update.game().currentSeat()).isEqualTo(1);
        }

        @Test
        void 빽도로_물러나_상대_말이_있는_칸에_서도_잡는다() {
            Game game = moving(side(at(0, 4)), side(at(0, 3)), YutResult.BACK_DO);

            Game.Update update = game.move(0, YutResult.BACK_DO, 0);

            assertThat(update.events()).contains(new Captured(0, 1, List.of(0), 3));
        }

        @Test
        void 입학하면서도_잡는다() {
            Game game = moving(Side.initial(), side(at(2, 3)), YutResult.GEOL);

            Game.Update update = game.move(0, YutResult.GEOL, 0);

            assertThat(update.events()).contains(new Captured(0, 1, List.of(2), 3));
        }

        @Test
        void 길이_달라도_같은_칸이면_잡는다() {
            // 상대는 지름길로 15에, 나는 바깥으로 14에서 온다
            Game game =
                    moving(side(at(0, 14)), side(on(0, Positions.DIAGONAL_TO_15)), YutResult.DO);

            Game.Update update = game.move(0, YutResult.DO, 0);

            assertThat(update.events()).contains(new Captured(0, 1, List.of(0), 15));
        }

        @Test
        void 자리_1도_자리_0의_말을_잡는다() {
            Game game =
                    new Game(
                            List.of(side(at(0, 6)), side(at(0, 4))),
                            1,
                            new Turn(List.of(YutResult.GAE), 0, 0),
                            null);

            Game.Update update = game.move(1, YutResult.GAE, 0);

            assertThat(update.events()).contains(new Captured(1, 0, List.of(0), 6));
            assertThat(update.game().side(0).hasPieceOnBoard()).isFalse();
            assertThat(update.game().currentSeat()).isEqualTo(1);
        }

        @Test
        void 두_편의_말이_같은_칸에_있는_게임은_만들_수_없다() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> moving(side(at(0, 3)), side(at(0, 3)), YutResult.DO));
        }
    }

    @Nested
    class 날기와_학년 {

        @Test
        void 말이_날면_학년_진급이_일어난다() {
            Game game = moving(side(at(0, 19)), Side.initial(), YutResult.DO);

            Game.Update update = game.move(0, YutResult.DO, 0);

            assertThat(update.events()).contains(new GradeUp(0, 1));
            assertThat(update.game().isOver()).isFalse();
            assertThat(update.events().getLast()).isEqualTo(new TurnChanged(1));
        }

        @Test
        void 업힌_말이_함께_날면_말마다_한_번씩_차례로_진급한다() {
            Game game = moving(side(flown(0), at(1, 19), at(2, 19)), Side.initial(), YutResult.DO);

            Game.Update update = game.move(0, YutResult.DO, 1);

            assertThat(update.events())
                    .filteredOn(GradeUp.class::isInstance)
                    .containsExactly(new GradeUp(0, 2), new GradeUp(0, 3));
        }

        @ParameterizedTest
        @CsvSource({"1,2,false", "2,3,false", "3,4,false", "4,4,true"})
        void 말이_난_수에_따라_학년이_정해지고_네_번째는_졸업이다(int finished, int grade, boolean graduated) {
            GradeUp up = new GradeUp(0, finished);

            assertThat(up.grade()).isEqualTo(grade);
            assertThat(up.graduated()).isEqualTo(graduated);
        }
    }

    @Nested
    class 승리 {

        @Test
        void 네_번째_말이_날면_졸업하고_남은_결과가_있어도_바로_끝난다() {
            Game game =
                    moving(
                            side(flown(0), flown(1), flown(2), at(3, 19)),
                            side(at(0, 5)),
                            YutResult.DO,
                            YutResult.MO);

            Game.Update update = game.move(0, YutResult.DO, 3);

            assertThat(update.events()).hasSize(3);
            assertThat(update.events().get(0)).isInstanceOf(Moved.class);
            assertThat(update.events().get(1)).isEqualTo(new GradeUp(0, 4));
            assertThat(update.events().get(2))
                    .isEqualTo(new GameOver(0, GameOver.Reason.COMPLETED));
            assertThat(update.game().winnerSeat()).isZero();
            assertThat(update.game().isOver()).isTrue();
            assertThat(update.game().turn().pending()).isEmpty();
            assertThat(update.game().turn().phase()).isEqualTo(Turn.Phase.END);
        }

        @Test
        void 업힌_두_말이_한꺼번에_날아_이길_수_있다() {
            Game game =
                    moving(
                            side(flown(0), flown(1), at(2, 19), at(3, 19)),
                            Side.initial(),
                            YutResult.GAE);

            Game.Update update = game.move(0, YutResult.GAE, 2);

            assertThat(update.events())
                    .containsSubsequence(
                            new GradeUp(0, 3),
                            new GradeUp(0, 4),
                            new GameOver(0, GameOver.Reason.COMPLETED));
        }

        @Test
        void 끝난_게임에서는_아무도_던지거나_움직일_수_없다() {
            Game over =
                    moving(
                                    side(flown(0), flown(1), flown(2), at(3, 19)),
                                    Side.initial(),
                                    YutResult.DO)
                            .move(0, YutResult.DO, 3)
                            .game();

            for (int seat = 0; seat < Game.SEATS; seat += 1) {
                int s = seat;
                rejected(() -> over.throwSticks(s, scripted(YutResult.DO)), Reason.GAME_OVER);
                rejected(() -> over.move(s, YutResult.DO, 0), Reason.GAME_OVER);
            }
        }
    }

    @Nested
    class 잘못된_요청 {

        @Test
        void 내_차례가_아니면_거절한다() {
            Game game = Game.start(0);

            rejected(() -> game.throwSticks(1, scripted(YutResult.DO)), Reason.NOT_YOUR_TURN);
            rejected(() -> game.move(1, YutResult.DO, 0), Reason.NOT_YOUR_TURN);
        }

        @Test
        void 던질_때_움직이거나_움직일_때_던지면_거절한다() {
            Game throwing = Game.start(0);
            Game movingNow = throwing.throwSticks(0, scripted(YutResult.DO)).game();

            rejected(() -> throwing.move(0, YutResult.DO, 0), Reason.NOT_MOVE_PHASE);
            rejected(
                    () -> movingNow.throwSticks(0, scripted(YutResult.DO)), Reason.NOT_THROW_PHASE);
        }

        @Test
        void 쌓이지_않은_결과는_거절한다() {
            Game game = moving(Side.initial(), Side.initial(), YutResult.DO);

            rejected(() -> game.move(0, YutResult.MO, 0), Reason.RESULT_NOT_PENDING);
            rejected(() -> game.move(0, null, 0), Reason.RESULT_NOT_PENDING);
        }

        @ParameterizedTest
        @CsvSource({"-1", "4", "99"})
        void 없는_말은_거절한다(int pieceId) {
            Game game = moving(Side.initial(), Side.initial(), YutResult.DO);

            rejected(() -> game.move(0, YutResult.DO, pieceId), Reason.PIECE_CANNOT_MOVE);
        }

        @Test
        void 날아간_말과_입학_대기_말의_빽도는_거절한다() {
            Game game = moving(side(flown(0), at(1, 3)), Side.initial(), YutResult.BACK_DO);

            rejected(() -> game.move(0, YutResult.BACK_DO, 0), Reason.PIECE_CANNOT_MOVE);
            rejected(() -> game.move(0, YutResult.BACK_DO, 2), Reason.PIECE_CANNOT_MOVE);
        }

        @Test
        void 없는_자리로는_게임을_만들거나_물을_수_없다() {
            assertThatIllegalArgumentException().isThrownBy(() -> Game.start(2));
            assertThatIllegalArgumentException().isThrownBy(() -> Game.start(-1));
            assertThatIllegalArgumentException().isThrownBy(() -> Game.start(0).side(2));
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new Game(List.of(Side.initial()), 0, Turn.start(), null));
            assertThatIllegalArgumentException()
                    .isThrownBy(
                            () ->
                                    new Game(
                                            List.of(Side.initial(), Side.initial()),
                                            0,
                                            Turn.start(),
                                            5));
        }
    }

    @Nested
    class 기권 {

        @Test
        void 차례가_아닌_자리도_질_수_있고_상대가_이긴다() {
            Game game = Game.start(0);

            Game.Update update = game.forfeit(1, GameOver.Reason.ABSENT_FORFEIT);

            assertThat(update.events())
                    .containsExactly(new GameOver(0, GameOver.Reason.ABSENT_FORFEIT));
            assertThat(update.game().winnerSeat()).isZero();
            assertThat(update.game().isOver()).isTrue();
            assertThat(update.game().currentSeat()).isZero();
            assertThat(update.game().turn()).isEqualTo(new Turn(List.of(), 0, 0));
        }

        @Test
        void 차례인_자리가_져도_상대가_이긴다() {
            Game.Update update = Game.start(0).forfeit(0, GameOver.Reason.IDLE_FORFEIT);

            assertThat(update.game().winnerSeat()).isEqualTo(1);
            assertThat(update.events())
                    .containsExactly(new GameOver(1, GameOver.Reason.IDLE_FORFEIT));
        }

        @Test
        void 끝난_게임은_기권할_수_없다() {
            Game over = Game.start(0).forfeit(1, GameOver.Reason.IDLE_FORFEIT).game();

            rejected(() -> over.forfeit(0, GameOver.Reason.ABSENT_FORFEIT), Reason.GAME_OVER);
        }

        @Test
        void 기권_이유로_졸업은_쓸_수_없다() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> Game.start(0).forfeit(0, GameOver.Reason.COMPLETED));
        }

        @Test
        void 없는_자리는_기권할_수_없다() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> Game.start(0).forfeit(2, GameOver.Reason.IDLE_FORFEIT));
        }

        @Test
        void 졸업으로_끝나면_이유는_COMPLETED다() {
            Game game =
                    moving(
                            side(flown(0), flown(1), flown(2), at(3, 19)),
                            side(at(0, 5)),
                            YutResult.DO);

            assertThat(game.move(0, YutResult.DO, 3).events())
                    .last()
                    .isEqualTo(new GameOver(0, GameOver.Reason.COMPLETED));
        }
    }

    @Nested
    class 자동_이동_제안 {

        @Test
        void 판_위의_말이_입학_대기_말보다_먼저다() {
            Game game = moving(side(at(2, 10)), Side.initial(), YutResult.GAE);

            assertThat(game.suggestMove()).isEqualTo(new Game.MoveChoice(YutResult.GAE, 2));
        }

        @Test
        void 도착까지_남은_칸이_더_적은_말을_고른다() {
            Game game = moving(side(at(0, 5), at(1, 14)), Side.initial(), YutResult.DO);

            assertThat(game.suggestMove().pieceId()).isEqualTo(1);
        }

        @Test
        void 남은_칸이_같으면_번호가_작은_말이다() {
            Game game = moving(side(at(2, 7), at(3, 7)), Side.initial(), YutResult.DO);

            assertThat(game.suggestMove().pieceId()).isEqualTo(2);
        }

        @Test
        void 입학_대기_말만_있으면_가장_작은_번호다() {
            Game game = moving(Side.initial(), Side.initial(), YutResult.YUT);

            assertThat(game.suggestMove()).isEqualTo(new Game.MoveChoice(YutResult.YUT, 0));
        }

        @Test
        void 쌓인_결과_중_먼저_쌓인_것을_쓴다() {
            Game game = moving(side(at(0, 3)), Side.initial(), YutResult.MO, YutResult.DO);

            assertThat(game.suggestMove().result()).isEqualTo(YutResult.MO);
        }

        @Test
        void 날아간_말은_고르지_않는다() {
            Game game = moving(side(flown(0), at(1, 3)), Side.initial(), YutResult.DO);

            assertThat(game.suggestMove().pieceId()).isEqualTo(1);
        }

        @Test
        void 빽도는_판_위의_말만_쓸_수_있다() {
            Game game = moving(side(at(3, 4)), Side.initial(), YutResult.BACK_DO);

            assertThat(game.suggestMove()).isEqualTo(new Game.MoveChoice(YutResult.BACK_DO, 3));
        }

        @Test
        void 던지기_단계에서는_제안할_수_없다() {
            rejected(() -> Game.start(0).suggestMove(), Reason.NOT_MOVE_PHASE);
        }

        @Test
        void 끝난_게임에서는_제안할_수_없다() {
            Game over = Game.start(0).forfeit(1, GameOver.Reason.IDLE_FORFEIT).game();

            rejected(over::suggestMove, Reason.GAME_OVER);
        }

        @Test
        void 제안한_이동은_그대로_실행할_수_있다() {
            Game game = moving(side(at(0, 8), at(1, 12)), Side.initial(), YutResult.GEOL);
            Game.MoveChoice choice = game.suggestMove();

            assertThat(game.move(0, choice.result(), choice.pieceId()).events()).isNotEmpty();
        }
    }
}
