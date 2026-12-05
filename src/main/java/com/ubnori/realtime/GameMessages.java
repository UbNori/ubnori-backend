package com.ubnori.realtime;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.MoveStep;
import com.ubnori.game.engine.Piece;
import com.ubnori.game.engine.PieceState;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.GameSession;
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
     * 행동 한 번의 결과: 사람의 던지기·이동, 서버가 대신 한 행동, 기권. 한 행동이 만든 이벤트를 일어난 순서대로 한 메시지에 담아 방 전체에 보낸다.
     *
     * @param seq 이 행동을 반영한 <b>뒤</b>의 상태 번호. 행동마다 1씩 는다
     * @param deadline 이 행동 뒤 차례의 마감(epoch 밀리초). 끝난 게임이거나 마감이 없으면 {@code null}
     * @param serverTime 보낼 때 서버 시각(epoch 밀리초). 클라이언트가 시계 차이를 보정한다
     * @param auto 서버가 대신 한 행동(시간 초과 자동 진행, 기권)이면 {@code true}
     */
    public record ActionMessage(
            String type,
            String gameId,
            long seq,
            Long deadline,
            long serverTime,
            boolean auto,
            List<EventMessage> events) {

        public ActionMessage {
            events = List.copyOf(events);
        }

        static ActionMessage of(
                String gameId, GameSessionService.Applied applied, long serverTime, boolean auto) {
            return new ActionMessage(
                    "ACTION",
                    gameId,
                    applied.session().seq(),
                    applied.session().turnDeadline() == null
                            ? null
                            : applied.session().turnDeadline().toEpochMilli(),
                    serverTime,
                    auto,
                    applied.events().stream().map(EventMessage::from).toList());
        }
    }

    /**
     * 자리의 접속 상태가 바뀌었다. 게임 상태를 바꾸지 않으므로 상태 번호가 없다({@link EmotedMessage}처럼 순서 규칙과 별개다).
     *
     * @param connected 그 자리가 판에 접속 중인지(연결이 하나라도 있는지)
     * @param graceDeadline 접속이 끊겼다면 이 시각(epoch 밀리초)까지 돌아오지 않으면 기권패. 접속 중이면 {@code null}
     */
    public record PresenceMessage(
            String type, String gameId, int seat, boolean connected, Long graceDeadline) {

        static PresenceMessage of(String gameId, int seat, boolean connected, Long graceDeadline) {
            return new PresenceMessage("PRESENCE", gameId, seat, connected, graceDeadline);
        }
    }

    /**
     * 지금 상태 전체. 처음 입장하거나 재접속한 사람이 {@code sync}로 요청하면 그 사람에게만 {@code /user/queue/snapshot}으로 보낸다.
     * 클라이언트는 이 {@code seq}보다 큰 {@code ACTION}만 이어서 적용한다.
     *
     * @param mySeat 요청한 사람의 자리
     * @param winnerSeat 이긴 자리. 진행 중이면 {@code null}
     * @param endReason 끝난 이유. 진행 중이면 {@code null}
     * @param deadline 이번 차례의 마감(epoch 밀리초). 끝난 게임이면 {@code null}
     * @param sides 자리별 말 4개
     * @param connected 자리별 접속 중 여부
     */
    public record SnapshotMessage(
            String type,
            String gameId,
            long seq,
            long serverTime,
            int mySeat,
            int currentSeat,
            Integer winnerSeat,
            GameEvent.GameOver.Reason endReason,
            TurnMessage turn,
            Long deadline,
            List<List<PieceMessage>> sides,
            List<Boolean> connected) {

        public SnapshotMessage {
            sides = sides.stream().map(List::copyOf).toList();
            connected = List.copyOf(connected);
        }

        static SnapshotMessage of(
                GameSession session, int mySeat, boolean[] connected, long serverTime) {
            List<Boolean> flags = new java.util.ArrayList<>();
            for (boolean flag : connected) {
                flags.add(flag);
            }
            return new SnapshotMessage(
                    "SNAPSHOT",
                    session.gameId(),
                    session.seq(),
                    serverTime,
                    mySeat,
                    session.game().currentSeat(),
                    session.game().winnerSeat(),
                    session.endReason(),
                    TurnMessage.from(session.game().turn()),
                    session.turnDeadline() == null ? null : session.turnDeadline().toEpochMilli(),
                    session.game().sides().stream()
                            .map(side -> side.pieces().stream().map(PieceMessage::from).toList())
                            .toList(),
                    flags);
        }
    }

    /**
     * 말 하나의 지금 자리.
     *
     * @param node 판 위의 말이면 칸 번호, 아니면 {@code null}. 지나온 길(발자취)은 보내지 않는다
     */
    public record PieceMessage(int id, PieceState state, Integer node) {

        static PieceMessage from(Piece piece) {
            return new PieceMessage(
                    piece.id(), piece.state(), piece.isOnBoard() ? piece.node() : null);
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
     * @param action 어느 요청이 실패했는지: {@code THROW}, {@code MOVE}, {@code EMOTE}, {@code SYNC}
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
