package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class GameSessionTest {

    private static final String ID = "11111111-2222-3333-4444-555555555555";

    @Test
    void 네_인자_생성자는_마감_없음_연속_0_끝난_이유_없음이다() {
        GameSession session = new GameSession(ID, List.of(1L, 2L), 0, Game.start(0));

        assertThat(session.turnDeadline()).isNull();
        assertThat(session.timeoutStreaks()).containsExactly(0, 0);
        assertThat(session.endReason()).isNull();
    }

    @Test
    void 연속_시간_초과는_두_자리_모두_있어야_하고_음수가_아니어야_한다() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                new GameSession(
                                        ID,
                                        List.of(1L, 2L),
                                        0,
                                        Game.start(0),
                                        null,
                                        List.of(0),
                                        null));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                new GameSession(
                                        ID,
                                        List.of(1L, 2L),
                                        0,
                                        Game.start(0),
                                        null,
                                        List.of(0, -1),
                                        null));
    }

    @Test
    void next는_상태_번호를_1_올리고_새_값을_넣는다() {
        GameSession session = new GameSession(ID, List.of(1L, 2L), 3, Game.start(0));
        Instant deadline = Instant.ofEpochMilli(5_000);

        GameSession next =
                session.next(
                        Game.start(1),
                        deadline,
                        List.of(1, 0),
                        GameEvent.GameOver.Reason.COMPLETED);

        assertThat(next.seq()).isEqualTo(4);
        assertThat(next.game()).isEqualTo(Game.start(1));
        assertThat(next.turnDeadline()).isEqualTo(deadline);
        assertThat(next.timeoutStreaks()).containsExactly(1, 0);
        assertThat(next.endReason()).isEqualTo(GameEvent.GameOver.Reason.COMPLETED);
        assertThat(next.playerIds()).containsExactly(1L, 2L);
    }

    @Test
    void 판_종류를_정하지_않으면_빠른_대전이다() {
        assertThat(new GameSession(ID, List.of(1L, 2L), 0, Game.start(0)).mode())
                .isEqualTo(GameMode.QUICK);
        assertThat(
                        new GameSession(
                                        ID,
                                        List.of(1L, 2L),
                                        0,
                                        Game.start(0),
                                        null,
                                        List.of(0, 0),
                                        null)
                                .mode())
                .isEqualTo(GameMode.QUICK);
    }

    @Test
    void 판_종류는_비워_둘_수_없다() {
        assertThatNullPointerException()
                .isThrownBy(
                        () ->
                                new GameSession(
                                        ID,
                                        List.of(1L, 2L),
                                        0,
                                        Game.start(0),
                                        null,
                                        List.of(0, 0),
                                        null,
                                        null));
    }

    @Test
    void 다음_상태도_판_종류를_이어받는다() {
        GameSession friendly =
                new GameSession(
                        ID,
                        List.of(1L, 2L),
                        0,
                        Game.start(0),
                        null,
                        List.of(0, 0),
                        null,
                        GameMode.FRIENDLY);

        assertThat(friendly.next(Game.start(0), null, List.of(0, 0), null).mode())
                .isEqualTo(GameMode.FRIENDLY);
    }

    @Test
    void 친선전만_랭킹에_반영하지_않는다() {
        assertThat(GameMode.QUICK.countsForRanking()).isTrue();
        assertThat(GameMode.FRIENDLY.countsForRanking()).isFalse();
    }
}
