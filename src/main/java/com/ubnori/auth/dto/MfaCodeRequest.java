package com.ubnori.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** 인증 앱에 나온 6자리 코드. */
public record MfaCodeRequest(
        @NotBlank(message = "인증 코드를 입력해 주세요.")
                @Pattern(regexp = "\\d{6}", message = "인증 코드는 6자리 숫자입니다.")
                String code) {}
