package com.ubnori.verification;

/** 학적 인증 정책 값. */
public final class VerificationPolicy {

    /** 심사가 끝난 증명서를 보관하는 기간(일). 지나면 파기한다(파기 배치는 별도). */
    public static final int DOCUMENT_RETENTION_DAYS = 30;

    private VerificationPolicy() {}
}
