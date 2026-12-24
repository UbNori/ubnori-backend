package com.ubnori.admin.dto;

import com.ubnori.global.time.Times;
import com.ubnori.user.AcademicStatus;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationStatus;
import com.ubnori.verification.VerificationType;
import java.time.Instant;

/** 심사 목록의 한 줄. 이메일 같은 개인정보는 상세에서만 보인다. */
public record AdminVerificationSummary(
        Long id,
        VerificationStatus status,
        VerificationType type,
        AcademicStatus academicStatus,
        Long universityId,
        String universityName,
        Long applicantId,
        String applicantNickname,
        Instant submittedAt) {

    public static AdminVerificationSummary from(VerificationRequest request) {
        return new AdminVerificationSummary(
                request.getId(),
                request.getStatus(),
                request.getType(),
                request.getAcademicStatus(),
                request.getUniversity().getId(),
                request.getUniversity().getName(),
                request.getUser().getId(),
                request.getUser().getNickname(),
                Times.toInstant(request.getCreatedAt()));
    }
}
