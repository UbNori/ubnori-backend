package com.ubnori.admin;

/** 감사 로그에 남기는 관리자 행동. */
public enum AuditAction {
    VIEW_DOCUMENT,
    APPROVE_VERIFICATION,
    REJECT_VERIFICATION,
    ENABLE_MFA,
    VERIFY_MFA,
    SUSPEND_USER,
    UNSUSPEND_USER,
    RESET_NICKNAME,
    DISMISS_REPORT
}
