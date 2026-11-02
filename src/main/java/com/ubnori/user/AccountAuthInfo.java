package com.ubnori.user;

/** 요청마다 권한을 판단하는 데 필요한 값만 읽는 조회용 뷰. 회원 전체를 읽지 않는다. */
public interface AccountAuthInfo {

    Role getRole();

    AccountStatus getAccountStatus();
}
