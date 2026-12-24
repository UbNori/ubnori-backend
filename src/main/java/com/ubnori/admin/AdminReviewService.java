package com.ubnori.admin;

import com.ubnori.admin.dto.AdminVerificationDetail;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.time.Times;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationDocumentRepository;
import com.ubnori.verification.VerificationErrorCode;
import com.ubnori.verification.VerificationPolicy;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationRequestRepository;
import com.ubnori.verification.VerificationReviewedEvent;
import com.ubnori.verification.VerificationStatus;
import com.ubnori.verification.VerificationType;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 학적 인증 심사(승인·반려). */
@Service
@RequiredArgsConstructor
public class AdminReviewService {

    static final String TARGET_TYPE = "VERIFICATION_REQUEST";

    private final VerificationRequestRepository requestRepository;
    private final VerificationDocumentRepository documentRepository;
    private final UserRepository userRepository;
    private final AdminAuditLogRepository auditLogRepository;
    private final ApplicationEventPublisher events;
    private final DuplicateDocumentFinder duplicateFinder;

    /** 승인한다. 최초 인증은 신청한 학교·학적 상태가 확정되고 계정이 ACTIVE가 된다. 변경 신청은 학적 상태만 바뀐다. */
    @Transactional
    public AdminVerificationDetail approve(Long adminId, Long requestId, String ipAddress) {
        Review review = lockForReview(requestId);
        LocalDateTime now = Times.now();
        User admin = userRepository.getReferenceById(adminId);

        review.request().approve(admin, now);
        String detail = "승인";
        AcademicStatus requested = review.request().getAcademicStatus();
        if (review.request().getType() == VerificationType.STATUS_CHANGE) {
            detail +=
                    ": "
                            + review.applicant().getAcademicStatus().label()
                            + " → "
                            + requested.label();
            review.applicant().changeAcademicStatus(requested);
        } else {
            review.applicant().approveVerification(review.request().getUniversity(), requested);
        }
        return finish(
                review,
                now,
                AuditAction.APPROVE_VERIFICATION,
                adminId,
                detail,
                ipAddress,
                VerificationStatus.APPROVED,
                null);
    }

    /** 반려한다. 사유 코드와 메모가 신청에 남고 신청자는 다시 신청할 수 있다. 최초 인증은 계정이 REJECTED가 되고, 변경 신청은 회원 정보를 바꾸지 않는다. */
    @Transactional
    public AdminVerificationDetail reject(
            Long adminId, Long requestId, RejectReason reason, String memo, String ipAddress) {
        Review review = lockForReview(requestId);
        LocalDateTime now = Times.now();
        User admin = userRepository.getReferenceById(adminId);

        review.request().reject(admin, reason, memo == null ? null : memo.strip(), now);
        if (review.request().getType() == VerificationType.INITIAL) {
            review.applicant().rejectVerification();
        }
        return finish(
                review,
                now,
                AuditAction.REJECT_VERIFICATION,
                adminId,
                "반려: " + reason,
                ipAddress,
                VerificationStatus.REJECTED,
                reason);
    }

    private record Review(VerificationRequest request, User applicant) {}

    /**
     * 처리할 신청과 신청자를 잠그고 처리할 수 있는 상태인지 확인한다. 두 관리자가 동시에 같은 신청을 처리해도 먼저 잠근 쪽만 진행하고 나머지는 이미 처리된 것으로 보고
     * 거절된다. 신청자의 계정 상태도 확인해, 심사 중에 정지된 회원을 승인으로 되살리지 않는다.
     */
    private Review lockForReview(Long requestId) {
        VerificationRequest request =
                requestRepository
                        .findByIdForUpdate(requestId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                CommonErrorCode.NOT_FOUND, "신청을 찾을 수 없습니다."));
        if (request.getStatus() != VerificationStatus.SUBMITTED) {
            throw new BusinessException(VerificationErrorCode.VERIFICATION_ALREADY_REVIEWED);
        }
        User applicant =
                userRepository
                        .findByIdForUpdate(request.getUser().getId())
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                CommonErrorCode.NOT_FOUND, "신청자를 찾을 수 없습니다."));
        // 최초 인증은 심사 중인 회원, 변경 신청은 인증을 마친 회원의 것만 처리한다.
        AccountStatus required =
                request.getType() == VerificationType.STATUS_CHANGE
                        ? AccountStatus.ACTIVE
                        : AccountStatus.UNDER_REVIEW;
        if (applicant.getAccountStatus() != required) {
            throw new BusinessException(VerificationErrorCode.APPLICANT_NOT_UNDER_REVIEW);
        }
        return new Review(request, applicant);
    }

    /** 증명서 파기일을 정하고, 감사 기록과 심사 완료 알림을 남기고, 처리된 신청을 돌려준다. */
    private AdminVerificationDetail finish(
            Review review,
            LocalDateTime now,
            AuditAction action,
            Long adminId,
            String detail,
            String ipAddress,
            VerificationStatus result,
            RejectReason rejectReason) {
        VerificationRequest request = review.request();
        List<VerificationDocument> documents =
                documentRepository.findByVerificationRequestIdOrderByIdAsc(request.getId());
        LocalDateTime purgeAt = now.plusDays(VerificationPolicy.DOCUMENT_RETENTION_DAYS);
        documents.forEach(document -> document.schedulePurge(purgeAt));

        auditLogRepository.save(
                AdminAuditLog.builder()
                        .admin(userRepository.getReferenceById(adminId))
                        .action(action)
                        .targetType(TARGET_TYPE)
                        .targetId(request.getId())
                        .detail(detail)
                        .ipAddress(ipAddress)
                        .build());
        events.publishEvent(
                new VerificationReviewedEvent(
                        request.getId(), review.applicant().getId(), result, rejectReason));
        return AdminVerificationDetail.of(
                request, documents, duplicateFinder.find(request, documents));
    }
}
