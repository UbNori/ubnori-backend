package com.ubnori.moderation;

import com.ubnori.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum ModerationErrorCode implements ErrorCode {
    /** 없는 판, 아직 저장되지 않은 판, 내가 두지 않은 판을 구분하지 않는다(남의 판 번호를 알아내지 못하게). */
    REPORT_GAME_NOT_FOUND(
            HttpStatus.NOT_FOUND, "신고할 수 있는 판을 찾을 수 없습니다. 판이 방금 끝났다면 잠시 뒤 다시 시도해 주세요."),
    REPORT_ALREADY_SUBMITTED(HttpStatus.CONFLICT, "이미 이 판의 상대를 신고했습니다."),
    REPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "신고를 찾을 수 없습니다."),
    /** 다른 관리자가 먼저 처리했거나 이미 처리된 신고. */
    REPORT_ALREADY_HANDLED(HttpStatus.CONFLICT, "이미 처리된 신고입니다."),
    CANNOT_SANCTION_ADMIN(HttpStatus.CONFLICT, "관리자는 제재할 수 없습니다."),
    /** 신고된 뒤 대상이 탈퇴했다. 정지·닉네임 변경은 할 수 없고, 신고는 기각으로 닫는다. */
    TARGET_WITHDRAWN(HttpStatus.CONFLICT, "탈퇴한 회원은 제재할 수 없습니다. 신고는 기각으로 닫아 주세요."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "회원을 찾을 수 없습니다."),
    USER_NOT_SUSPENDED(HttpStatus.CONFLICT, "정지된 회원이 아닙니다.");

    private final HttpStatus status;
    private final String message;

    ModerationErrorCode(HttpStatus status, String message) {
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
