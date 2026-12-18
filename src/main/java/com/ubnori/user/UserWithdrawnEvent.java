package com.ubnori.user;

/** 회원이 탈퇴했다. 탈퇴가 커밋된 뒤에 대기열·방·증명서 파일처럼 DB 밖의 것을 정리한다. */
public record UserWithdrawnEvent(long userId) {}
