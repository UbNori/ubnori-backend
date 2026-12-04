package com.ubnori.realtime;

import com.ubnori.game.engine.GameRuleException;
import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 대전 요청이 거절된 이유 중, 규칙 위반(엔진의 {@link GameRuleException.Reason})과 이모티콘 쿨다운. 판 상태 오류(없는 판, 참가자 아님, 오래된
 * 번호)는 {@code GameErrorCode}가 따로 갖고 있다. 코드는 클라이언트가 분기에 쓰므로 한 번 정하면 바꾸지 않는다.
 */
public enum GameActionErrorCode implements ErrorCode {
    GAME_OVER(HttpStatus.CONFLICT, "이미 끝난 게임입니다."),
    NOT_YOUR_TURN(HttpStatus.CONFLICT, "내 차례가 아닙니다."),
    NOT_THROW_PHASE(HttpStatus.CONFLICT, "지금은 윷을 던질 때가 아닙니다. 쌓인 결과를 말에 써 주세요."),
    NOT_MOVE_PHASE(HttpStatus.CONFLICT, "지금은 말을 움직일 때가 아닙니다. 윷을 먼저 던져 주세요."),
    RESULT_NOT_PENDING(HttpStatus.CONFLICT, "쌓여 있지 않은 던지기 결과입니다."),
    PIECE_CANNOT_MOVE(HttpStatus.CONFLICT, "그 말은 이 결과로 움직일 수 없습니다."),
    /** 같은 판에서 같은 회원이 이모티콘을 쿨다운 안에 또 보냈다. */
    EMOTE_COOLDOWN(HttpStatus.TOO_MANY_REQUESTS, "이모티콘을 너무 자주 보내고 있습니다. 잠시 후 다시 보내 주세요.");

    private final HttpStatus status;
    private final String message;

    GameActionErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    /** 엔진의 거절 사유를 같은 이름의 코드로 옮긴다. */
    public static GameActionErrorCode of(GameRuleException.Reason reason) {
        return valueOf(reason.name());
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String message() {
        return message;
    }
}
