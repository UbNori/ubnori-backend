package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Piece;
import com.ubnori.game.engine.PieceState;
import com.ubnori.game.engine.RandomThrower;
import com.ubnori.game.engine.Side;
import com.ubnori.game.engine.ThrowOdds;
import com.ubnori.game.engine.Thrower;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** 저장 형식이 상태를 잃지 않는지, 그리고 이미 저장된 게임을 앞으로도 읽을 수 있는지 확인한다. */
class GameStateCodecTest {

    private static final String ID = "11111111-2222-3333-4444-555555555555";

    private final GameStateCodec codec = new GameStateCodec();

    @Test
    void 무작위로_끝까지_둔_게임의_모든_순간이_그대로_복원된다() {
        int checked = 0;
        for (long seed = 0; seed < 200; seed += 1) {
            Random random = new Random(seed);
            Thrower thrower = new RandomThrower(random, ThrowOdds.STANDARD_FLAT_PROBABILITY);
            GameSession session = new GameSession(ID, List.of(10L, 20L), 0, Game.start(0));
            for (int step = 0; !session.game().isOver(); step += 1) {
                assertThat(step).as("seed %d의 게임이 끝나지 않는다", seed).isLessThan(5_000);
                Game next = playAny(session.game(), thrower, random);
                session =
                        session.next(
                                next,
                                next.isOver() ? null : Instant.ofEpochMilli(1_000L * (step + 1)),
                                List.of(step % 3, (step / 3) % 3),
                                next.isOver() ? GameEvent.GameOver.Reason.COMPLETED : null);

                assertThat(codec.decode(codec.encode(session))).isEqualTo(session);
                checked += 1;
            }
        }
        assertThat(checked).isGreaterThan(5_000);
    }

    /** 이 문자열은 운영 중 Redis에 남아 있을 수 있는 형식이다. 이 테스트가 깨지면 형식 버전을 올려야 한다. */
    @Test
    void 버전_1로_저장된_게임을_읽는다() {
        String stored =
                """
                {"version":1,"gameId":"%s","playerIds":[10,20],"seq":7,"currentSeat":1,
                 "winnerSeat":null,
                 "turn":{"pending":["MO","BACK_DO"],"throwsLeft":0,"bonusThrows":1},
                 "sides":[
                   [{"state":"ON_BOARD","trail":[0,1,2]},{"state":"FINISHED","trail":[]},
                    {"state":"WAITING","trail":[]},{"state":"WAITING","trail":[]}],
                   [{"state":"WAITING","trail":[]},{"state":"WAITING","trail":[]},
                    {"state":"WAITING","trail":[]},{"state":"WAITING","trail":[]}]]}
                """
                        .formatted(ID);

        GameSession session = codec.decode(stored);

        List<Piece> pieces = new ArrayList<>(Side.initial().pieces());
        pieces.set(0, new Piece(0, PieceState.ON_BOARD, List.of(0, 1, 2)));
        pieces.set(1, new Piece(1, PieceState.FINISHED, List.of()));
        Game expected =
                new Game(
                        List.of(new Side(pieces), Side.initial()),
                        1,
                        new Turn(List.of(YutResult.MO, YutResult.BACK_DO), 0, 1),
                        null);
        assertThat(session).isEqualTo(new GameSession(ID, List.of(10L, 20L), 7, expected));
    }

    /** 버전 2에는 판 종류가 없다. 그 시절에는 빠른 대전 말고 판을 만드는 길이 없었으므로 빠른 대전으로 읽는다. */
    @Test
    void 버전_2_저장물은_빠른_대전으로_읽는다() {
        String stored =
                """
                {"version":2,"gameId":"%s","playerIds":[10,20],"seq":3,"currentSeat":0,
                 "winnerSeat":null,
                 "turn":{"pending":[],"throwsLeft":1,"bonusThrows":0},
                 "sides":[
                   [{"state":"WAITING","trail":[]},{"state":"WAITING","trail":[]},
                    {"state":"WAITING","trail":[]},{"state":"WAITING","trail":[]}],
                   [{"state":"WAITING","trail":[]},{"state":"WAITING","trail":[]},
                    {"state":"WAITING","trail":[]},{"state":"WAITING","trail":[]}]],
                 "turnDeadlineMillis":1700000020123,"timeoutStreaks":[1,0],"endReason":null}
                """
                        .formatted(ID);

        GameSession session = codec.decode(stored);

        assertThat(session.mode()).isEqualTo(GameMode.QUICK);
        assertThat(session.seq()).isEqualTo(3);
        assertThat(session.timeoutStreaks()).containsExactly(1, 0);
    }

    @Test
    void 판_종류가_저장되고_읽힌다() {
        for (GameMode mode : GameMode.values()) {
            GameSession session =
                    new GameSession(
                            ID,
                            List.of(10L, 20L),
                            2,
                            Game.start(0),
                            Instant.ofEpochMilli(5_000),
                            List.of(0, 0),
                            null,
                            mode);

            assertThat(codec.encode(session)).contains("\"mode\":\"" + mode.name() + "\"");
            assertThat(codec.decode(codec.encode(session))).isEqualTo(session);
        }
    }

    @Test
    void 마감과_연속_시간_초과와_끝난_이유가_그대로_복원된다() {
        Game over = Game.start(0).forfeit(1, GameEvent.GameOver.Reason.IDLE_FORFEIT).game();
        GameSession running =
                new GameSession(
                        ID,
                        List.of(10L, 20L),
                        4,
                        Game.start(1),
                        Instant.ofEpochMilli(1_700_000_020_123L),
                        List.of(2, 0),
                        null);
        GameSession finished =
                new GameSession(
                        ID,
                        List.of(10L, 20L),
                        5,
                        over,
                        null,
                        List.of(0, 1),
                        GameEvent.GameOver.Reason.IDLE_FORFEIT);

        assertThat(codec.decode(codec.encode(running))).isEqualTo(running);
        assertThat(codec.decode(codec.encode(finished))).isEqualTo(finished);
        assertThat(codec.encode(running)).contains("\"turnDeadlineMillis\":1700000020123");
    }

    @Test
    void 저장할_때는_형식_버전을_적는다() {
        GameSession session = new GameSession(ID, List.of(10L, 20L), 0, Game.start(1));

        assertThat(codec.encode(session)).contains("\"version\":3");
    }

    @Test
    void 모르는_형식_버전은_읽지_않는다() {
        String newer =
                codec.encode(new GameSession(ID, List.of(10L, 20L), 0, Game.start(0)))
                        .replace("\"version\":3", "\"version\":4");

        assertThatThrownBy(() -> codec.decode(newer))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("4");
    }

    @Test
    void 규칙상_불가능한_저장값은_읽지_않는다() {
        String broken =
                codec.encode(new GameSession(ID, List.of(10L, 20L), 0, Game.start(0)))
                        .replaceFirst(
                                "\\{\"state\":\"WAITING\",\"trail\":\\[]}",
                                "{\"state\":\"ON_BOARD\",\"trail\":[]}");

        assertThatThrownBy(() -> codec.decode(broken)).isInstanceOf(IllegalArgumentException.class);
    }

    private static Game playAny(Game game, Thrower thrower, Random random) {
        int seat = game.currentSeat();
        if (game.turn().phase() == Turn.Phase.THROW) {
            return game.throwSticks(seat, thrower).game();
        }
        record Choice(YutResult result, int pieceId) {}
        List<Choice> choices = new ArrayList<>();
        for (YutResult result : game.turn().pending()) {
            for (Piece piece : game.side(seat).pieces()) {
                if (game.side(seat).canUse(piece, result)) {
                    choices.add(new Choice(result, piece.id()));
                }
            }
        }
        Choice choice = choices.get(random.nextInt(choices.size()));
        return game.move(seat, choice.result(), choice.pieceId()).game();
    }
}
