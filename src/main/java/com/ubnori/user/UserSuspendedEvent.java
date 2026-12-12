package com.ubnori.user;

/** 회원을 정지했다. 정지가 커밋된 뒤에 대기열·방처럼 DB 밖의 것을 정리한다. */
public record UserSuspendedEvent(long userId) {}
