package com.ubnori.auth.dto;

import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;

public record SignupResponse(
        Long userId, String email, String nickname, AccountStatus accountStatus) {

    public static SignupResponse from(User user) {
        return new SignupResponse(
                user.getId(), user.getEmail(), user.getNickname(), user.getAccountStatus());
    }
}
