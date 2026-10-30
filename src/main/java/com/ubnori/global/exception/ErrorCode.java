package com.ubnori.global.exception;

import org.springframework.http.HttpStatus;

/**
 * 에러 코드 규약. 공통 코드는 {@link CommonErrorCode}, 도메인별 코드는 각 패키지에서 이 인터페이스를 구현한 enum으로 만든다 (예:
 * AuthErrorCode). code는 클라이언트가 분기에 쓰므로 한 번 정하면 바꾸지 않는다.
 */
public interface ErrorCode {

    String code();

    HttpStatus status();

    String message();
}
