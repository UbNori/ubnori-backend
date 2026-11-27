package com.ubnori.game.engine;

/** 규칙에 어긋나는 요청. {@link #reason()}으로 사유를 구분해 요청한 사람에게만 알려 줄 수 있다. 게임 상태는 바뀌지 않는다. */
public class GameRuleException extends RuntimeException {

    /** 거절 사유. */
    public enum Reason {
        /** 이미 끝난 게임 */
        GAME_OVER,
        /** 내 차례가 아니다 */
        NOT_YOUR_TURN,
        /** 지금은 던질 때가 아니다(쌓인 결과를 말에 써야 한다) */
        NOT_THROW_PHASE,
        /** 지금은 움직일 때가 아니다(던져야 한다) */
        NOT_MOVE_PHASE,
        /** 쌓여 있지 않은 던지기 결과 */
        RESULT_NOT_PENDING,
        /** 없는 말이거나 그 결과를 쓸 수 없는 말 */
        PIECE_CANNOT_MOVE
    }

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    public GameRuleException(Reason reason) {
        super("규칙에 어긋나는 요청: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
