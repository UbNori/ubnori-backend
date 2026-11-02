package com.ubnori.global.exception;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.global.response.ApiResponse.FieldViolation;
import com.ubnori.global.security.AccessDeniedCodes;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 모든 예외를 {@link ApiResponse} 형식으로 바꾼다. 스프링이 던지는 표준 예외(404, 405, 415 등)는 {@link
 * ResponseEntityExceptionHandler}가 이미 나눠 주므로 응답 본문만 우리 형식으로 바꾼다.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException e) {
        ErrorCode code = e.getErrorCode();
        if (code.status().is5xxServerError()) {
            log.error("[{}] {}", code.code(), e.getMessage(), e);
        } else {
            log.warn("[{}] {}", code.code(), e.getMessage());
        }
        return ResponseEntity.status(code.status())
                .body(ApiResponse.fail(code, e.getMessage(), null));
    }

    /** 컨트롤러 밖(서비스 등)에서 {@code @Validated}로 걸린 검증 실패. */
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException e) {
        List<FieldViolation> details =
                e.getConstraintViolations().stream()
                        .map(
                                v ->
                                        new FieldViolation(
                                                fieldName(v.getPropertyPath()), v.getMessage()))
                        .toList();
        log.warn("[{}] 검증 실패 {}", CommonErrorCode.INVALID_INPUT.code(), details);
        return ResponseEntity.status(CommonErrorCode.INVALID_INPUT.status())
                .body(ApiResponse.fail(CommonErrorCode.INVALID_INPUT, null, details));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException e) {
        return respond(AccessDeniedCodes.of(e));
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiResponse<Void>> handleAuthentication(AuthenticationException e) {
        return respond(CommonErrorCode.UNAUTHORIZED);
    }

    /** 예상하지 못한 오류. 내부 정보가 새지 않도록 메시지는 고정 문구만 내보내고 원인은 로그에만 남긴다. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e) {
        log.error("처리되지 않은 예외", e);
        return respond(CommonErrorCode.INTERNAL_ERROR);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<FieldViolation> details = new ArrayList<>();
        ex.getBindingResult()
                .getFieldErrors()
                .forEach(f -> details.add(new FieldViolation(f.getField(), f.getDefaultMessage())));
        ex.getBindingResult()
                .getGlobalErrors()
                .forEach(
                        g ->
                                details.add(
                                        new FieldViolation(
                                                g.getObjectName(), g.getDefaultMessage())));
        return invalidInput(status, details);
    }

    /** {@code @RequestParam}, {@code @PathVariable}에 붙인 제약 조건 검증 실패. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<FieldViolation> details = new ArrayList<>();
        ex.getParameterValidationResults()
                .forEach(
                        result ->
                                result.getResolvableErrors()
                                        .forEach(
                                                error ->
                                                        details.add(
                                                                new FieldViolation(
                                                                        result.getMethodParameter()
                                                                                .getParameterName(),
                                                                        error
                                                                                .getDefaultMessage()))));
        return invalidInput(status, details);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        // 메시지에 요청 본문 조각(비밀번호 등)이 섞일 수 있어 예외 종류만 남긴다.
        log.warn(
                "[{}] {}", CommonErrorCode.MALFORMED_REQUEST.code(), ex.getClass().getSimpleName());
        return ResponseEntity.status(status)
                .body(ApiResponse.fail(CommonErrorCode.MALFORMED_REQUEST));
    }

    /** 스프링 표준 예외의 응답 본문(ProblemDetail)을 공통 형식으로 바꾼다. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex,
            @Nullable Object body,
            HttpHeaders headers,
            HttpStatusCode statusCode,
            WebRequest request) {
        CommonErrorCode code = CommonErrorCode.from(statusCode);
        if (statusCode.is5xxServerError()) {
            log.error("[{}] {}", code.code(), ex.getMessage(), ex);
        } else {
            log.warn("[{}] {}", code.code(), ex.getMessage());
        }
        return ResponseEntity.status(statusCode).headers(headers).body(ApiResponse.fail(code));
    }

    /** 경로는 "메서드.파라미터.필드"처럼 길게 나오므로 사용자에게는 마지막 이름만 보여 준다. */
    private static String fieldName(Path path) {
        String name = "";
        for (Path.Node node : path) {
            name = node.getName();
        }
        return name;
    }

    private ResponseEntity<Object> invalidInput(
            HttpStatusCode status, List<FieldViolation> details) {
        log.warn("[{}] 검증 실패 {}", CommonErrorCode.INVALID_INPUT.code(), details);
        return ResponseEntity.status(status)
                .body(ApiResponse.fail(CommonErrorCode.INVALID_INPUT, null, details));
    }

    private ResponseEntity<ApiResponse<Void>> respond(ErrorCode code) {
        return ResponseEntity.status(code.status()).body(ApiResponse.fail(code));
    }
}
