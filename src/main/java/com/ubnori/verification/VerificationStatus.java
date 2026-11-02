package com.ubnori.verification;

/** 학적 인증 신청의 상태. 계정 상태(AccountStatus)와는 별개로, 신청 한 건의 심사 결과를 나타낸다. */
public enum VerificationStatus {
    SUBMITTED,
    APPROVED,
    REJECTED
}
