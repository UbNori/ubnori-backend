package com.ubnori.global.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ubnori.global.exception.ErrorCode;
import java.util.List;

/**
 * 모든 API가 쓰는 공통 응답 형식.
 *
 * <pre>
 * 성공: {"success": true, "data": {...}}
 * 실패: {"success": false, "error": {"code": "INVALID_INPUT", "message": "...", "details": [...]}}
 * </pre>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(boolean success, T data, ErrorBody error) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null);
    }

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(true, null, null);
    }

    public static ApiResponse<Void> fail(ErrorCode errorCode) {
        return fail(errorCode, null, null);
    }

    /** message가 null이면 에러 코드의 기본 메시지를 쓴다. details는 필드별 오류가 있을 때만 채운다. */
    public static ApiResponse<Void> fail(
            ErrorCode errorCode, String message, List<FieldViolation> details) {
        String text = message == null || message.isBlank() ? errorCode.message() : message;
        List<FieldViolation> list = details == null || details.isEmpty() ? null : details;
        return new ApiResponse<>(false, null, new ErrorBody(errorCode.code(), text, list));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorBody(String code, String message, List<FieldViolation> details) {}

    public record FieldViolation(String field, String reason) {}
}
