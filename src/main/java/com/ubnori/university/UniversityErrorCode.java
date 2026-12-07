package com.ubnori.university;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/** 학교를 다룰 때의 오류. */
public enum UniversityErrorCode implements ErrorCode {
    /** 없는 학교, 심볼이 없는 학교, 저장소에 파일이 없는 경우. */
    SYMBOL_NOT_FOUND(HttpStatus.NOT_FOUND, "학교 심볼이 없습니다.");

    private final HttpStatus status;
    private final String message;

    UniversityErrorCode(HttpStatus status, String message) {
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
