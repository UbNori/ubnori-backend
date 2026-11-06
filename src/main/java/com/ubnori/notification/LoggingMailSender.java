package com.ubnori.notification;

import lombok.extern.slf4j.Slf4j;

/** 실제로 보내지 않고 내용을 로그로 남긴다. 로컬 개발용이라 받는 사람 주소와 본문이 그대로 찍힌다(운영에서 쓰면 안 된다). */
@Slf4j
public class LoggingMailSender implements MailSender {

    @Override
    public void send(MailMessage message) {
        log.info(
                "[메일 발송 대체(로그)] 받는 사람={} 제목={}\n{}",
                message.to(),
                message.subject(),
                message.body());
    }
}
