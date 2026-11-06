package com.ubnori.global.security;

import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;

/** 스프링 시큐리티 권한 이름 규칙. 역할은 ROLE_*, 계정 상태는 STATUS_* 로 표현한다. */
public final class AccountAuthorities {

    private static final String ROLE_PREFIX = "ROLE_";
    private static final String STATUS_PREFIX = "STATUS_";

    public static final String ADMIN = role(Role.ADMIN);
    public static final String ACTIVE = status(AccountStatus.ACTIVE);
    public static final String SUSPENDED = status(AccountStatus.SUSPENDED);

    /** 관리자가 2단계 인증(TOTP)을 등록했다(DB 기준). */
    public static final String MFA_ENROLLED = "MFA_ENROLLED";

    /** 관리자가 이 로그인에서 2단계 인증 코드를 입력했고, 등록도 그대로 유효하다. */
    public static final String MFA_VERIFIED = "MFA_VERIFIED";

    private AccountAuthorities() {}

    public static String role(Role role) {
        return ROLE_PREFIX + role.name();
    }

    public static String status(AccountStatus status) {
        return STATUS_PREFIX + status.name();
    }
}
