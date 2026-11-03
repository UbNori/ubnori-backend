package com.ubnori.admin.dto;

import com.ubnori.global.time.Times;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.AccountStatus;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationStatus;
import java.time.Instant;
import java.util.List;

/**
 * 심사 화면용 상세. 신청자가 고른 학교·학적 상태와 신청자 정보, 올린 증명서 목록을 한 번에 준다. 증명서 파일 자체는 열람용 URL(별도 API)로만 볼 수 있어,
 * 여기에는 파일 키를 내리지 않고 문서 번호만 준다.
 */
public record AdminVerificationDetail(
        Long id,
        VerificationStatus status,
        AcademicStatus academicStatus,
        University university,
        Applicant applicant,
        Instant submittedAt,
        Instant reviewedAt,
        String reviewedBy,
        RejectReason rejectReason,
        String rejectMemo,
        List<Document> documents) {

    public record University(Long id, String name) {}

    /** 신청자. accountStatus는 지금 계정 상태(신청 당시가 아님). */
    public record Applicant(Long id, String nickname, String email, AccountStatus accountStatus) {}

    /**
     * @param contentType 파일 키의 확장자로 알아낸 종류(application/pdf, image/jpeg, image/png)
     * @param purged 보관 기간이 지나 파일을 파기했는지. true면 열람할 수 없다.
     */
    public record Document(Long id, String contentType, Instant uploadedAt, boolean purged) {}

    public static AdminVerificationDetail of(
            VerificationRequest request, List<VerificationDocument> documents) {
        return new AdminVerificationDetail(
                request.getId(),
                request.getStatus(),
                request.getAcademicStatus(),
                new University(request.getUniversity().getId(), request.getUniversity().getName()),
                new Applicant(
                        request.getUser().getId(),
                        request.getUser().getNickname(),
                        request.getUser().getEmail(),
                        request.getUser().getAccountStatus()),
                Times.toInstant(request.getCreatedAt()),
                Times.toInstant(request.getReviewedAt()),
                request.getReviewedBy() == null ? null : request.getReviewedBy().getNickname(),
                request.getRejectReason(),
                request.getRejectMemo(),
                documents.stream()
                        .map(
                                d ->
                                        new Document(
                                                d.getId(),
                                                d.contentType(),
                                                Times.toInstant(d.getCreatedAt()),
                                                d.getPurgedAt() != null))
                        .toList());
    }
}
