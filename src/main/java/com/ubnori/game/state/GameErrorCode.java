package com.ubnori.game.state;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/** 진행 중인 게임을 다룰 때의 오류. 규칙에 어긋난 행동은 엔진의 {@code GameRuleException}이 따로 알려 준다. */
public enum GameErrorCode implements ErrorCode {
    /** 없는 게임이거나, 끝난 지 오래돼 상태가 지워졌다. */
    GAME_NOT_FOUND(HttpStatus.NOT_FOUND, "게임을 찾을 수 없습니다."),
    NOT_GAME_PLAYER(HttpStatus.FORBIDDEN, "이 게임의 참가자가 아닙니다."),
    /** 보낸 상태 번호가 최신이 아니다(두 번 누른 요청, 늦게 도착한 요청). 최신 상태를 다시 받는다. */
    GAME_STATE_STALE(HttpStatus.CONFLICT, "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러와 주세요."),
    /** 같은 게임의 다른 요청을 처리하는 중이라 이번 요청은 반영하지 않았다. */
    GAME_BUSY(HttpStatus.CONFLICT, "다른 요청을 처리하는 중입니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String message;

    GameErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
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
