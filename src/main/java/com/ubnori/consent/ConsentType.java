package com.ubnori.consent;

/** 동의를 받는 문서의 종류. 셋 모두 필수다. */
public enum ConsentType {
    /** 이용약관 */
    TERMS_OF_SERVICE,
    /** 개인정보처리방침 */
    PRIVACY_POLICY,
    /** 증명서 수집 항목·목적·보유기간에 대한 별도 동의 */
    DOCUMENT_COLLECTION
}
