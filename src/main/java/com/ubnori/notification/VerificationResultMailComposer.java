package com.ubnori.notification;

import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationType;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 학적 인증 심사 결과(승인·반려)를 신청자에게 보낼 메일로 만든다. */
@Component
@RequiredArgsConstructor
public class VerificationResultMailComposer {

    static final String APPROVED_SUBJECT = "[윱놀이] 학적 인증이 승인되었어요";
    static final String REJECTED_SUBJECT = "[윱놀이] 학적 인증이 반려되었어요";

    static final String CHANGE_APPROVED_SUBJECT = "[윱놀이] 학적 상태 변경이 승인되었어요";
    static final String CHANGE_REJECTED_SUBJECT = "[윱놀이] 학적 상태 변경이 반려되었어요";

    private final MailTemplates templates;
    private final MailProperties properties;

    /** 처리된(승인 또는 반려) 신청에 대한 메일. 신청자와 학교가 읽혀 있어야 한다. */
    public MailMessage compose(VerificationRequest request) {
        String nickname = request.getUser().getNickname();
        String to = request.getUser().getEmail();
        boolean change = request.getType() == VerificationType.STATUS_CHANGE;
        return switch (request.getStatus()) {
            case APPROVED ->
                    new MailMessage(
                            to,
                            change ? CHANGE_APPROVED_SUBJECT : APPROVED_SUBJECT,
                            templates.render(
                                    change
                                            ? "verification-change-approved.txt"
                                            : "verification-approved.txt",
                                    Map.of(
                                            "nickname", nickname,
                                            "university", request.getUniversity().getName(),
                                            "status", request.getAcademicStatus().label(),
                                            "appUrl", properties.appUrl())));
            case REJECTED ->
                    new MailMessage(
                            to,
                            change ? CHANGE_REJECTED_SUBJECT : REJECTED_SUBJECT,
                            templates.render(
                                    change
                                            ? "verification-change-rejected.txt"
                                            : "verification-rejected.txt",
                                    Map.of(
                                            "nickname", nickname,
                                            "reason", describe(request.getRejectReason()),
                                            "memoLine", memoLine(request.getRejectMemo()),
                                            "appUrl", properties.appUrl())));
            case SUBMITTED -> throw new IllegalArgumentException("아직 처리되지 않은 신청에는 결과 메일이 없습니다.");
        };
    }

    /** 신청자가 무엇을 고치면 되는지 알 수 있게 쓴 반려 사유 안내. 새 사유 코드를 더하면 여기서 컴파일 오류가 나서 문구를 빠뜨리지 않는다. */
    static String describe(RejectReason reason) {
        return switch (reason) {
            case UNREADABLE -> "서류를 읽을 수 없었어요. 글자가 또렷하게 보이도록 다시 촬영하거나 스캔해 주세요.";
            case SCHOOL_MISMATCH -> "서류에 적힌 학교가 신청한 학교와 달랐어요. 신청한 학교의 증명서를 올려 주세요.";
            case WRONG_DOCUMENT_TYPE -> "서류 종류가 맞지 않았어요. 재학·휴학·졸업 상태에 맞는 증명서를 올려 주세요.";
            case ISSUE_DATE_EXPIRED -> "서류를 발급한 지 오래되었어요. 최근에 발급받은 증명서를 올려 주세요.";
            case SUSPECTED_FORGERY -> "서류의 진위를 확인하기 어려웠어요. 원본 서류로 다시 제출해 주세요.";
            case OTHER -> "아래 안내를 확인해 주세요.";
        };
    }

    private static String memoLine(String memo) {
        return memo == null || memo.isBlank() ? "" : "관리자 안내: " + memo.strip() + "\n";
    }
}
