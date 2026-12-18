package com.ubnori.auth;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum AuthErrorCode implements ErrorCode {
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 가입된 이메일입니다."),
    NICKNAME_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 사용 중인 닉네임입니다."),
    /** 이메일이 없는 경우와 비밀번호가 틀린 경우를 구분하지 않는다. 가입 여부를 알아내는 데 쓰이지 않도록 하기 위해서다. */
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),
    ACCOUNT_SUSPENDED(HttpStatus.FORBIDDEN, "이용이 정지된 계정입니다."),
    /** 학적 인증을 마치지 않은 계정(인증 전·심사 중·반려)이 인증 후에만 쓸 수 있는 기능을 부를 때. 프런트는 이 코드로 인증 화면으로 안내한다. */
    VERIFICATION_REQUIRED(HttpStatus.FORBIDDEN, "학적 인증을 완료한 뒤 이용할 수 있습니다."),
    /** 없거나, 만료됐거나, 이미 사용한 Refresh 토큰. 원인을 구분해 알려주지 않는다. */
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "로그인이 만료되었습니다. 다시 로그인해 주세요."),
    /** 401이 아니다: 프런트는 401을 로그인 만료로 읽고 재발급을 시도한다. */
    WITHDRAW_PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "비밀번호가 올바르지 않습니다."),
    WITHDRAW_ADMIN_NOT_ALLOWED(HttpStatus.CONFLICT, "관리자 계정은 탈퇴할 수 없습니다."),
    WITHDRAW_GAME_IN_PROGRESS(HttpStatus.CONFLICT, "진행 중인 판이 끝난 뒤에 탈퇴할 수 있습니다.");

    private final HttpStatus status;
    private final String message;

    AuthErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String message() {
        return message;
    }
}
