package com.ubnori.notification;

/** 메일을 한 번 보낸다. 재시도는 호출하는 쪽({@link MailDispatcher})이 한다. */
public interface MailSender {

    /**
     * @throws MailSendException 보내지 못했을 때
     */
    void send(MailMessage message);
}
