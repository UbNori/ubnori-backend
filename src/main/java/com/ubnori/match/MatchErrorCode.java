package com.ubnori.match;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/** 매칭 줄을 다룰 때의 오류. */
public enum MatchErrorCode implements ErrorCode {
    /** 이미 진행 중인 판이 있어 줄에 설 수 없다. 그 판으로 돌아가야 한다. */
    MATCH_ALREADY_IN_GAME(HttpStatus.CONFLICT, "이미 진행 중인 대전이 있습니다."),

    /** 만들어 둔 친선전 방이 있어 줄에 설 수 없다. 방을 취소하거나 방에서 판이 시작돼야 한다. */
    MATCH_HAS_ROOM(HttpStatus.CONFLICT, "만들어 둔 친선전 방이 있어 줄에 설 수 없습니다.");

    private final HttpStatus status;
    private final String message;

    MatchErrorCode(HttpStatus status, String message) {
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
