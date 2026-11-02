package com.ubnori.verification;

/** 반려 사유 코드. OTHER일 때는 보충 설명(메모)으로 이유를 적는다. */
public enum RejectReason {
    UNREADABLE,
    SCHOOL_MISMATCH,
    WRONG_DOCUMENT_TYPE,
    ISSUE_DATE_EXPIRED,
    SUSPECTED_FORGERY,
    OTHER
}
