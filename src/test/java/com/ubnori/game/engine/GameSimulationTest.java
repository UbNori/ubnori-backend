package com.ubnori.game.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * 무작위로 던지고 무작위로 고르며 많은 판을 끝까지 둔다. 사람이 떠올리지 못한 상황에서도 규칙의 약속이 깨지지 않는지 확인한다. 시드를 고정해 실패하면 같은 판이 다시
 * 재현된다.
 */
class GameSimulationTest {

    private static final int GAMES = 1_000;
    private static final int ACTION_LIMIT = 5_000;

    private record Move(YutResult result, int pieceId) {}

    private int captures;
    private int stacks;
    private int backDoMoves;
    private int multiFinishes;
    private final int[] wins = new int[Game.SEATS];

    @Test
    void 무작위로_둔_모든_판이_규칙을_지키며_한_명의_승자로_끝난다() {
        for (int seed = 0; seed < GAMES; seed += 1) {
            play(seed);
        }

        // 시뮬레이션이 중요한 상황을 실제로 지나갔는지(검사가 공허하지 않은지)
        assertThat(captures).isGreaterThan(GAMES);
        assertThat(stacks).isGreaterThan(GAMES);
        assertThat(backDoMoves).isGreaterThan(GAMES / 2);
        assertThat(multiFinishes).isGreaterThan(GAMES / 10);
        assertThat(wins[0]).isGreaterThan(GAMES / 4);
        assertThat(wins[1]).isGreaterThan(GAMES / 4);
    }

    private void play(int seed) {
        Thrower thrower = new RandomThrower(new Random(seed), 0.5);
        Random chooser = new Random(seed * 31L + 7);
        Game game = Game.start(seed % Game.SEATS);
        int[] graded = new int[Game.SEATS];

        for (int action = 0; !game.isOver(); action += 1) {
            assertThat(action).as("판 %d가 끝나지 않는다", seed).isLessThan(ACTION_LIMIT);
            int seat = game.currentSeat();
            Game.Update update;
            if (game.turn().phase() == Turn.Phase.THROW) {
                update = game.throwSticks(seat, thrower);
            } else {
                assertThat(game.turn().phase()).isEqualTo(Turn.Phase.MOVE);
                List<Move> legal = legalMoves(game);
                assertThat(legal).as("판 %d: 움직일 차례인데 둘 수가 없다 %s", seed, game).isNotEmpty();
                Move chosen = legal.get(chooser.nextInt(legal.size()));
                update = game.move(seat, chosen.result(), chosen.pieceId());
            }
            check(seed, game, update, graded);
            game = update.game();
        }

        int winner = game.winnerSeat();
        wins[winner] += 1;
        assertThat(game.side(winner).finishedCount()).isEqualTo(Side.PIECES);
        assertThat(game.side(1 - winner).finishedCount()).isLessThan(Side.PIECES);
        assertThat(graded[winner]).as("진급 사건 수").isEqualTo(Side.PIECES);
    }

    private static List<Move> legalMoves(Game game) {
        Side side = game.side(game.currentSeat());
        List<Move> moves = new ArrayList<>();
        for (YutResult result : game.turn().pending()) {
            for (Piece piece : side.pieces()) {
                if (side.canUse(piece, result)) {
                    moves.add(new Move(result, piece.id()));
                }
            }
        }
        return moves;
    }

    private void check(int seed, Game before, Game.Update update, int[] graded) {
        Game after = update.game();
        List<GameEvent> events = update.events();
        assertThat(events).isNotEmpty();

        for (int seat = 0; seat < Game.SEATS; seat += 1) {
            assertThat(after.side(seat).finishedCount())
                    .as("판 %d: 날아간 말은 줄지 않는다", seed)
                    .isGreaterThanOrEqualTo(before.side(seat).finishedCount());
        }
        for (GameEvent event : events) {
            switch (event) {
                case GameEvent.Captured captured -> {
                    captures += 1;
                    assertThat(captured.capturedSeat()).isEqualTo(1 - captured.seat());
                    for (int id : captured.pieceIds()) {
                        assertThat(before.side(captured.capturedSeat()).piece(id).node())
                                .isEqualTo(captured.node());
                        assertThat(after.side(captured.capturedSeat()).piece(id).state())
                                .isEqualTo(PieceState.WAITING);
                    }
                    assertThat(after.currentSeat())
                            .as("판 %d: 잡으면 차례가 이어진다", seed)
                            .isEqualTo(captured.seat());
                }
                case GameEvent.Moved moved -> {
                    if (!moved.step().stackedWith().isEmpty()) {
                        stacks += 1;
                    }
                    if (moved.step().result().isBack()) {
                        backDoMoves += 1;
                    }
                    if (moved.step().finished() && moved.step().pieceIds().size() > 1) {
                        multiFinishes += 1;
                    }
                }
                case GameEvent.GradeUp up -> {
                    graded[up.seat()] += 1;
                    assertThat(up.finishedCount())
                            .as("판 %d: 학년은 빠짐없이 차례로 오른다", seed)
                            .isEqualTo(graded[up.seat()]);
                }
                case GameEvent.TurnChanged changed -> {
                    assertThat(changed.seat()).isEqualTo(1 - before.currentSeat());
                    assertThat(after.turn()).isEqualTo(Turn.start());
                    assertThat(events.getLast()).isEqualTo(changed);
                }
                case GameEvent.GameOver over -> {
                    assertThat(after.winnerSeat()).isEqualTo(over.winnerSeat());
                    assertThat(events.getLast()).isEqualTo(over);
                }
                case GameEvent.Thrown thrown ->
                        assertThat(thrown.seat()).isEqualTo(before.currentSeat());
            }
        }
        if (events.stream().noneMatch(GameEvent.TurnChanged.class::isInstance)) {
            assertThat(after.currentSeat()).isEqualTo(before.currentSeat());
        }
    }
}
