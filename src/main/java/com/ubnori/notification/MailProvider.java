package com.ubnori.notification;

/** 메일을 실제로 어떻게 보낼지. */
public enum MailProvider {
    /** 보내지 않고 로그로만 남긴다. 로컬 개발용. */
    LOG,
    /** AWS SES로 보낸다. 개발·운영. */
    SES
}
