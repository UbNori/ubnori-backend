package com.ubnori.verification.dto;

import com.ubnori.global.time.Times;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationStatus;
import com.ubnori.verification.VerificationType;
import java.time.Instant;

/**
 * 내 학적 인증 현황. 화면은 accountStatus로 어느 단계인지 정하고, request로 신청 내용과 반려 사유를 보여 준다.
 *
 * @param request 가장 최근 신청. 한 번도 신청하지 않았으면 null
 */
public record VerificationStatusResponse(
        AccountStatus accountStatus, CurrentInfo current, RequestInfo request) {

    /** 지금 인증돼 있는 학교와 학적 상태. 변경 신청이 대기·반려여도 이 값은 그대로다. */
    public record CurrentInfo(
            Long universityId, String universityName, AcademicStatus academicStatus) {}

    public record RequestInfo(
            Long id,
            VerificationType type,
            VerificationStatus status,
            Long universityId,
            String universityName,
            AcademicStatus academicStatus,
            Instant submittedAt,
            Instant reviewedAt,
            RejectReason rejectReason,
            String rejectMemo) {}

    public static VerificationStatusResponse of(User user, VerificationRequest request) {
        return new VerificationStatusResponse(
                user.getAccountStatus(), currentOf(user), requestOf(request));
    }

    private static CurrentInfo currentOf(User user) {
        if (user.getUniversity() == null) {
            return null;
        }
        return new CurrentInfo(
                user.getUniversity().getId(),
                user.getUniversity().getName(),
                user.getAcademicStatus());
    }

    private static RequestInfo requestOf(VerificationRequest request) {
        if (request == null) {
            return null;
        }
        return new RequestInfo(
                request.getId(),
                request.getType(),
                request.getStatus(),
                request.getUniversity().getId(),
                request.getUniversity().getName(),
                request.getAcademicStatus(),
                Times.toInstant(request.getCreatedAt()),
                Times.toInstant(request.getReviewedAt()),
                request.getRejectReason(),
                request.getRejectMemo());
    }
}
