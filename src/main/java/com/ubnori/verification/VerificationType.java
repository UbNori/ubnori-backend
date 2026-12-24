package com.ubnori.verification;

/** 인증 신청의 종류. */
public enum VerificationType {
    /** 최초 학적 인증(반려 뒤 다시 내는 것 포함). 심사하는 동안 계정이 심사 중이다. */
    INITIAL,
    /** 인증을 마친 회원의 학적 상태 변경. 계정은 ACTIVE를 유지한다. */
    STATUS_CHANGE
}
