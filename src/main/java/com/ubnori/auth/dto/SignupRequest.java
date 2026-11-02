package com.ubnori.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SignupRequest(
        @NotBlank(message = "이메일을 입력해 주세요.")
                @Email(message = "이메일 형식이 올바르지 않습니다.")
                @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
                String email,
        /*
         * 영문과 숫자를 모두 포함한 8~64자. BCrypt는 72바이트까지만 읽으므로 한 글자가 1바이트인 문자(영문·숫자·특수문자)만 허용한다.
         */
        @NotBlank(message = "비밀번호를 입력해 주세요.")
                @Pattern(
                        regexp = "^(?=.*[A-Za-z])(?=.*\\d)[\\x21-\\x7E]{8,64}$",
                        message = "비밀번호는 영문과 숫자를 포함한 8~64자의 영문·숫자·특수문자여야 합니다.")
                String password,
        @NotBlank(message = "닉네임을 입력해 주세요.")
                @Pattern(
                        regexp = "^[가-힣a-zA-Z0-9_]{2,12}$",
                        message = "닉네임은 한글, 영문, 숫자, _ 로 2~12자여야 합니다.")
                String nickname) {

    /** 로그에 실수로 찍혀도 비밀번호가 새지 않게 가린다. */
    @Override
    public String toString() {
        return "SignupRequest[nickname=" + nickname + ", password=***]";
    }
}
