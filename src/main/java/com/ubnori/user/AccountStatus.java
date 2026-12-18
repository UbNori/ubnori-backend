package com.ubnori.user;

public enum AccountStatus {
    PENDING_VERIFICATION,
    UNDER_REVIEW,
    ACTIVE,
    REJECTED,
    SUSPENDED,
    /** 스스로 탈퇴했다. 개인정보는 지워졌고 행만 남는다(다른 회원의 기록이 참조한다). */
    WITHDRAWN
}
