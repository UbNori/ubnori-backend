package com.ubnori.admin.dto;

import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;

/** 신고당한 회원(또는 정지를 해제한 회원)의 지금 모습. */
public record ReportedUser(Long userId, String nickname, AccountStatus accountStatus) {

    public static ReportedUser from(User user) {
        return new ReportedUser(user.getId(), user.getNickname(), user.getAccountStatus());
    }
}
