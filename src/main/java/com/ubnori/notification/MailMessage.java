package com.ubnori.notification;

/** 보낼 메일 한 통. 본문은 일반 텍스트다(HTML이 아니라서 내용이 마크업으로 해석되지 않는다). */
public record MailMessage(String to, String subject, String body) {}
