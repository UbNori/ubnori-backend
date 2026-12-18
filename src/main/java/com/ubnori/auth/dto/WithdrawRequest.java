package com.ubnori.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record WithdrawRequest(
        @NotBlank(message = "비밀번호를 입력해 주세요.") @Size(max = 64, message = "비밀번호는 64자 이하여야 합니다.")
                String password) {

    /** 로그에 실수로 찍혀도 비밀번호가 새지 않게 가린다. */
    @Override
    public String toString() {
        return "WithdrawRequest[password=***]";
    }
}
