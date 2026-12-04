package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.MoveStep;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService.Applied;
import com.ubnori.global.exception.CommonErrorCode;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 클라이언트와의 약속인 메시지 모양을 JSON 글자 그대로 고정한다. 필드 이름·순서·null 처리가 바뀌면 여기서 실패한다. */
class GameMessagesTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private static Applied applied(long seq, GameEvent... events) {
        GameSession session = new GameSession("g1", List.of(10L, 20L), seq, Game.start(0));
        return new Applied(session, List.of(events));
    }

    @Test
    void 여섯_이벤트가_약속한_모양으로_한_메시지에_순서대로_담긴다() {
        Turn turn = new Turn(List.of(YutResult.YUT, YutResult.DO), 1, 2);
        MoveStep step =
                new MoveStep(
                        List.of(0, 1),
                        YutResult.YUT,
                        3,
                        List.of(4, 5, 6, 7),
                        7,
                        false,
                        false,
                        List.of(1));
        Applied applied =
                applied(
                        7,
                        new GameEvent.Thrown(0, YutResult.YUT, turn),
                        new GameEvent.Moved(0, step, turn),
                        new GameEvent.Captured(0, 1, List.of(2, 3), 7),
                        new GameEvent.GradeUp(0, 1),
                        new GameEvent.TurnChanged(1),
                        new GameEvent.GameOver(0, GameEvent.GameOver.Reason.COMPLETED));

        String actual = json.writeValueAsString(GameMessages.ActionMessage.of("g1", applied));

        assertThat(actual)
                .isEqualTo(
                        "{\"type\":\"ACTION\",\"gameId\":\"g1\",\"seq\":7,\"events\":["
                                + "{\"type\":\"THROWN\",\"seat\":0,\"result\":\"YUT\","
                                + "\"turn\":{\"pending\":[\"YUT\",\"DO\"],\"throwsLeft\":1,\"bonusThrows\":2}},"
                                + "{\"type\":\"MOVED\",\"seat\":0,\"step\":{\"pieceIds\":[0,1],"
                                + "\"result\":\"YUT\",\"from\":3,\"path\":[4,5,6,7],\"to\":7,"
                                + "\"finished\":false,\"returnedToWaiting\":false,\"stackedWith\":[1]},"
                                + "\"turn\":{\"pending\":[\"YUT\",\"DO\"],\"throwsLeft\":1,\"bonusThrows\":2}},"
                                + "{\"type\":\"CAPTURED\",\"seat\":0,\"capturedSeat\":1,"
                                + "\"pieceIds\":[2,3],\"node\":7},"
                                + "{\"type\":\"GRADE_UP\",\"seat\":0,\"finishedCount\":1,"
                                + "\"grade\":2,\"graduated\":false},"
                                + "{\"type\":\"TURN_CHANGED\",\"seat\":1},"
                                + "{\"type\":\"GAME_OVER\",\"winnerSeat\":0,\"reason\":\"COMPLETED\"}]}");
    }

    @Test
    void 날기의_도착_칸은_빠지지_않고_null로_나간다() {
        MoveStep fly =
                new MoveStep(
                        List.of(0), YutResult.MO, 18, List.of(19), null, true, false, List.of());
        Applied applied = applied(3, new GameEvent.Moved(1, fly, new Turn(List.of(), 0, 0)));

        String actual = json.writeValueAsString(GameMessages.ActionMessage.of("g1", applied));

        assertThat(actual).contains("\"to\":null").contains("\"finished\":true");
    }

    @Test
    void 네_번째_말이_날면_졸업으로_나간다() {
        Applied applied = applied(9, new GameEvent.GradeUp(1, 4));

        String actual = json.writeValueAsString(GameMessages.ActionMessage.of("g1", applied));

        assertThat(actual)
                .contains(
                        "{\"type\":\"GRADE_UP\",\"seat\":1,\"finishedCount\":4,\"grade\":4,\"graduated\":true}");
    }

    @Test
    void 행동의_상태_번호는_행동을_반영한_뒤의_번호다() {
        Applied applied = applied(42, new GameEvent.TurnChanged(1));

        assertThat(GameMessages.ActionMessage.of("g1", applied).seq()).isEqualTo(42);
    }

    @Test
    void 이모티콘_메시지는_상태_번호_없이_자리와_코드만_담는다() {
        String actual = json.writeValueAsString(GameMessages.EmotedMessage.of("g1", 1, Emote.GG));

        assertThat(actual)
                .isEqualTo("{\"type\":\"EMOTED\",\"gameId\":\"g1\",\"seat\":1,\"emote\":\"GG\"}");
    }

    @Test
    void 오류_메시지는_요청_종류와_공통_오류_몸체를_담는다() {
        String actual =
                json.writeValueAsString(
                        GameMessages.ErrorMessage.of(
                                "g1", "MOVE", GameActionErrorCode.NOT_YOUR_TURN));

        assertThat(actual)
                .isEqualTo(
                        "{\"type\":\"ERROR\",\"gameId\":\"g1\",\"action\":\"MOVE\","
                                + "\"error\":{\"code\":\"NOT_YOUR_TURN\",\"message\":\"내 차례가 아닙니다.\"}}");
    }

    @Test
    void 게임_번호가_없는_오류는_gameId가_null이다() {
        String actual =
                json.writeValueAsString(
                        GameMessages.ErrorMessage.of(null, "THROW", CommonErrorCode.INVALID_INPUT));

        assertThat(actual).contains("\"gameId\":null").contains("\"code\":\"INVALID_INPUT\"");
    }
}
