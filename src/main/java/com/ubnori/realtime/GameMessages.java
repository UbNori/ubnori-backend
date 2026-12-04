package com.ubnori.realtime;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.MoveStep;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.global.exception.ErrorCode;
import com.ubnori.global.response.ApiResponse;
import java.util.List;

/**
 * 클라이언트와 주고받는 메시지의 모양. 엔진의 {@link GameEvent}를 그대로 내보내지 않고 여기서 따로 정한 모양으로 바꾼다: 엔진 클래스를 고쳐도 클라이언트와의
 * 약속이 흔들리지 않게 하려는 것이다. 모든 메시지의 첫 필드는 종류를 가르는 {@code type}이다. 값이 없는 필드(예: 날기의 도착 칸)도 빼지 않고 {@code
 * null}로 낸다.
 */
public final class GameMessages {

    private GameMessages() {}

    /**
     * 행동(던지기·이동) 한 번의 결과. 한 행동이 만든 이벤트를 일어난 순서대로 한 메시지에 담아 방 전체에 보낸다.
     *
     * @param seq 이 행동을 반영한 <b>뒤</b>의 상태 번호. 행동마다 1씩 는다
     */
    public record ActionMessage(String type, String gameId, long seq, List<EventMessage> events) {

        public ActionMessage {
            events = List.copyOf(events);
        }

        static ActionMessage of(String gameId, GameSessionService.Applied applied) {
            return new ActionMessage(
                    "ACTION",
                    gameId,
                    applied.session().seq(),
                    applied.events().stream().map(EventMessage::from).toList());
        }
    }

    /**
     * 이모티콘.
     *
     * @param seq 지금 상태 번호 그대로(이모티콘은 게임 상태를 바꾸지 않아 올리지 않는다)
     */
    public record EmotedMessage(String type, String gameId, int seat, Emote emote) {

        static EmotedMessage of(String gameId, int seat, Emote emote) {
            return new EmotedMessage("EMOTED", gameId, seat, emote);
        }
    }

    /**
     * 요청이 거절됐다는 알림. 요청한 사람에게만 간다.
     *
     * @param action 어느 요청이 실패했는지: {@code THROW}, {@code MOVE}, {@code EMOTE}
     */
    public record ErrorMessage(
            String type, String gameId, String action, ApiResponse.ErrorBody error) {

        static ErrorMessage of(String gameId, String action, ErrorCode code) {
            return new ErrorMessage("ERROR", gameId, action, ApiResponse.fail(code).error());
        }
    }

    /** 한 행동에서 일어난 일 하나. */
    public sealed interface EventMessage {

        /** 새 이벤트가 생기면 컴파일이 깨지도록 {@code default} 없이 모든 경우를 적는다. */
        static EventMessage from(GameEvent event) {
            return switch (event) {
                case GameEvent.Thrown e ->
                        new ThrownMessage(
                                "THROWN", e.seat(), e.result(), TurnMessage.from(e.turn()));
                case GameEvent.Moved e ->
                        new MovedMessage(
                                "MOVED",
                                e.seat(),
                                StepMessage.from(e.step()),
                                TurnMessage.from(e.turn()));
                case GameEvent.Captured e ->
                        new CapturedMessage(
                                "CAPTURED", e.seat(), e.capturedSeat(), e.pieceIds(), e.node());
                case GameEvent.GradeUp e ->
                        new GradeUpMessage(
                                "GRADE_UP", e.seat(), e.finishedCount(), e.grade(), e.graduated());
                case GameEvent.TurnChanged e -> new TurnChangedMessage("TURN_CHANGED", e.seat());
                case GameEvent.GameOver e ->
                        new GameOverMessage("GAME_OVER", e.winnerSeat(), e.reason());
            };
        }
    }

    public record ThrownMessage(String type, int seat, YutResult result, TurnMessage turn)
            implements EventMessage {}

    public record MovedMessage(String type, int seat, StepMessage step, TurnMessage turn)
            implements EventMessage {}

    public record CapturedMessage(
            String type, int seat, int capturedSeat, List<Integer> pieceIds, int node)
            implements EventMessage {}

    public record GradeUpMessage(
            String type, int seat, int finishedCount, int grade, boolean graduated)
            implements EventMessage {}

    public record TurnChangedMessage(String type, int seat) implements EventMessage {}

    public record GameOverMessage(String type, int winnerSeat, GameEvent.GameOver.Reason reason)
            implements EventMessage {}

    /** 던지기·이동 직후의 차례 상태. */
    public record TurnMessage(List<YutResult> pending, int throwsLeft, int bonusThrows) {

        static TurnMessage from(Turn turn) {
            return new TurnMessage(turn.pending(), turn.throwsLeft(), turn.bonusThrows());
        }
    }

    /** 말(업힌 묶음)이 이동한 한 걸음. 화면이 이동을 연출하는 데 쓴다. */
    public record StepMessage(
            List<Integer> pieceIds,
            YutResult result,
            int from,
            List<Integer> path,
            Integer to,
            boolean finished,
            boolean returnedToWaiting,
            List<Integer> stackedWith) {

        static StepMessage from(MoveStep step) {
            return new StepMessage(
                    step.pieceIds(),
                    step.result(),
                    step.from(),
                    step.path(),
                    step.to(),
                    step.finished(),
                    step.returnedToWaiting(),
                    step.stackedWith());
        }
    }
}
