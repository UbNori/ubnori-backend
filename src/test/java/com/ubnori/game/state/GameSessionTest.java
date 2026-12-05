package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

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
}
