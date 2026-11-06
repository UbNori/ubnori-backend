package com.ubnori.notification;

import lombok.Getter;

/** 메일을 보내지 못했다. retryable이 false면 같은 요청을 다시 보내도 소용없는 오류(주소 거절 등)다. */
@Getter
public class MailSendException extends RuntimeException {

    private final boolean retryable;

    public MailSendException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }
}
