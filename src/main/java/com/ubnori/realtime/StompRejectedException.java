package com.ubnori.realtime;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.messaging.MessagingException;

/**
 * STOMP 프레임을 규칙에 따라 거절한다. 메시지에는 에러 코드만 담는다(토큰·입력값을 오류 메시지나 로그에 남기지 않기 위해). 오류 처리기가 이 코드로 ERROR 프레임을
 * 만든다.
 */
public class StompRejectedException extends MessagingException {

    private final transient ErrorCode errorCode;

    public StompRejectedException(ErrorCode errorCode) {
        super(errorCode.code());
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}
