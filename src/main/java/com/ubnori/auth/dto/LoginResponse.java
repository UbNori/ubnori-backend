package com.ubnori.auth.dto;

import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;

/** 토큰 발급(#7)이 붙으면 이 응답에 토큰이 추가된다. */
public record LoginResponse(Long userId, String nickname, AccountStatus accountStatus) {

    public static LoginResponse from(User user) {
        return new LoginResponse(user.getId(), user.getNickname(), user.getAccountStatus());
    }
}
