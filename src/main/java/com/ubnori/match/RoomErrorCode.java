package com.ubnori.match;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/** 친선전 방을 다룰 때의 오류. 코드는 클라이언트가 분기에 쓰므로 바꾸지 않는다. */
public enum RoomErrorCode implements ErrorCode {
    /** 없는 코드, 만료, 이미 시작됨, 형식 오류, 방장을 쓸 수 없음. 코드를 알아내는 데 쓰이지 않게 구분하지 않는다. */
    ROOM_NOT_FOUND(HttpStatus.NOT_FOUND, "방을 찾을 수 없습니다. 코드를 확인해 주세요."),

    ROOM_OWN_ROOM(HttpStatus.CONFLICT, "내가 만든 방에는 들어갈 수 없습니다."),

    ROOM_ALREADY_IN_GAME(HttpStatus.CONFLICT, "이미 진행 중인 대전이 있습니다."),

    /** 빠른 대전 줄에 서 있거나 짝이 확정돼 판을 만드는 중이다. */
    ROOM_IN_QUEUE(HttpStatus.CONFLICT, "빠른 대전을 기다리는 중이라 친선전 방을 쓸 수 없습니다."),

    /** 입장하려는 사람에게 자기 방이 있다. 먼저 그 방을 취소해야 한다. */
    ROOM_HAS_ROOM(HttpStatus.CONFLICT, "만들어 둔 방이 있습니다. 먼저 그 방을 취소해 주세요.");

    private final HttpStatus status;
    private final String message;

    RoomErrorCode(HttpStatus status, String message) {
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
