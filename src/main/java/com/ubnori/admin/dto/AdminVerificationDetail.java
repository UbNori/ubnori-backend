package com.ubnori.admin.dto;

import com.ubnori.global.time.Times;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.AccountStatus;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationStatus;
import com.ubnori.verification.VerificationType;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 심사 화면용 상세. 신청자가 고른 학교·학적 상태와 신청자 정보, 올린 증명서 목록을 한 번에 준다. 증명서 파일 자체는 열람용 URL(별도 API)로만 볼 수 있어,
 * 여기에는 파일 키를 내리지 않고 문서 번호만 준다.
 */
public record AdminVerificationDetail(
        Long id,
        VerificationStatus status,
        VerificationType type,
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
    /** academicStatus는 지금 회원의 학적 상태다(변경 신청이면 무엇에서 무엇으로 바꾸는지 보인다). 최초 인증 전이면 null. */
    public record Applicant(
            Long id,
            String nickname,
            String email,
            AccountStatus accountStatus,
            AcademicStatus academicStatus) {}

    /**
     * @param contentType 파일 키의 확장자로 알아낸 종류(application/pdf, image/jpeg, image/png)
     * @param purged 보관 기간이 지나 파일을 파기했는지. true면 열람할 수 없다.
     * @param duplicates 이 파일과 **내용이 똑같은** 파일이 올라온 다른 신청들(최신 순). 비어 있으면 중복이 없다. 같은 증명서를 여러 계정이 쓰는 대리
     *     인증을 가려내는 데 쓰는 경고이고, 자동으로 막지는 않는다(심사자가 판단한다).
     */
    public record Document(
            Long id,
            String contentType,
            Instant uploadedAt,
            boolean purged,
            List<DuplicateOf> duplicates) {}

    /**
     * 같은 파일이 쓰인 다른 신청.
     *
     * @param sameApplicant true면 같은 회원의 다른 신청이다(예: 반려된 뒤 같은 파일을 다시 올림). false면 다른 회원이 같은 파일을 썼다는
     *     뜻이라 더 주의해서 봐야 한다.
     */
    public record DuplicateOf(
            Long requestId,
            Long documentId,
            Long applicantId,
            String applicantNickname,
            VerificationStatus status,
            Instant submittedAt,
            boolean sameApplicant) {}

    /**
     * @param duplicates 문서 번호별 중복 목록. 없는 문서는 비어 있는 것으로 본다.
     */
    public static AdminVerificationDetail of(
            VerificationRequest request,
            List<VerificationDocument> documents,
            Map<Long, List<DuplicateOf>> duplicates) {
        return new AdminVerificationDetail(
                request.getId(),
                request.getStatus(),
                request.getType(),
                request.getAcademicStatus(),
                new University(request.getUniversity().getId(), request.getUniversity().getName()),
                new Applicant(
                        request.getUser().getId(),
                        request.getUser().getNickname(),
                        request.getUser().getEmail(),
                        request.getUser().getAccountStatus(),
                        request.getUser().getAcademicStatus()),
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
                                                d.getPurgedAt() != null,
                                                duplicates.getOrDefault(d.getId(), List.of())))
                        .toList());
    }
}
