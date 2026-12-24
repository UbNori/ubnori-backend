package com.ubnori.verification;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum VerificationErrorCode implements ErrorCode {
    /** 이미 심사 중이라 다시 신청할 수 없다. 심사 결과(승인·반려)를 기다린다. */
    VERIFICATION_IN_REVIEW(HttpStatus.CONFLICT, "이미 학적 인증을 신청해 심사 중입니다."),
    ALREADY_VERIFIED(HttpStatus.CONFLICT, "이미 학적 인증을 마쳤습니다."),
    /** 없거나 참여하지 않는 학교. */
    UNIVERSITY_CHANGE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "학교는 바꿀 수 없습니다. 지금 학교의 증명서를 올려 주세요."),
    SAME_ACADEMIC_STATUS(HttpStatus.BAD_REQUEST, "지금 학적 상태와 같습니다."),
    INVALID_UNIVERSITY(HttpStatus.BAD_REQUEST, "선택한 학교를 찾을 수 없습니다."),
    /** 증명서 파일을 쓸 수 없다(남의 파일, 올리지 않음, 종류·크기 위반, 이미 쓴 파일, 중복). 사유는 메시지로 내려간다. */
    INVALID_DOCUMENT(HttpStatus.BAD_REQUEST, "증명서 파일을 확인할 수 없습니다."),
    /** 다른 관리자가 먼저 처리했거나 이미 처리된 신청. 최신 상태를 다시 불러온다. */
    VERIFICATION_ALREADY_REVIEWED(HttpStatus.CONFLICT, "이미 처리된 신청입니다."),
    /** 심사하는 사이에 신청자의 계정 상태가 바뀌었다(예: 정지). 승인·반려로 되돌리지 않는다. */
    APPLICANT_NOT_UNDER_REVIEW(HttpStatus.CONFLICT, "신청자의 계정 상태가 바뀌어 처리할 수 없습니다."),
    /** 보관 기간이 지나 파일을 파기했다. 더 이상 열람할 수 없다. */
    DOCUMENT_PURGED(HttpStatus.GONE, "보관 기간이 지나 파기된 증명서입니다."),
    /** 파일 저장소(S3)에 연결하지 못했다. 잠시 뒤 다시 시도하면 된다. */
    STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "파일 저장소에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String message;

    VerificationErrorCode(HttpStatus status, String message) {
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
