package com.ubnori.verification.dto;

import com.ubnori.user.AcademicStatus;
import com.ubnori.user.AccountStatus;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationStatus;
import java.time.Instant;
import java.time.ZoneId;

/**
 * 내 학적 인증 현황. 화면은 accountStatus로 어느 단계인지 정하고, request로 신청 내용과 반려 사유를 보여 준다.
 *
 * @param request 가장 최근 신청. 한 번도 신청하지 않았으면 null
 */
public record VerificationStatusResponse(AccountStatus accountStatus, RequestInfo request) {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 반려 사유(rejectReason, rejectMemo)는 status가 REJECTED일 때만 채워진다. */
    public record RequestInfo(
            Long id,
            VerificationStatus status,
            Long universityId,
            String universityName,
            AcademicStatus academicStatus,
            Instant submittedAt,
            Instant reviewedAt,
            RejectReason rejectReason,
            String rejectMemo) {}

    public static VerificationStatusResponse of(
            AccountStatus accountStatus, VerificationRequest request) {
        if (request == null) {
            return new VerificationStatusResponse(accountStatus, null);
        }
        return new VerificationStatusResponse(
                accountStatus,
                new RequestInfo(
                        request.getId(),
                        request.getStatus(),
                        request.getUniversity().getId(),
                        request.getUniversity().getName(),
                        request.getAcademicStatus(),
                        request.getCreatedAt().atZone(SEOUL).toInstant(),
                        request.getReviewedAt() == null
                                ? null
                                : request.getReviewedAt().atZone(SEOUL).toInstant(),
                        request.getRejectReason(),
                        request.getRejectMemo()));
    }
}
