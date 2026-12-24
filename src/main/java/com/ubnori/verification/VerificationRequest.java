package com.ubnori.verification;

import com.ubnori.global.entity.BaseTimeEntity;
import com.ubnori.university.University;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 학적 인증 신청 한 건. 반려되면 새 신청으로 재제출하며 지난 신청은 기록으로 남는다. 회원당 심사 대기(SUBMITTED) 신청은 하나만 존재할 수 있고, 이는 DB의 유일
 * 제약(pending_user_id)이 보장한다.
 */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VerificationRequest extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** 신청자가 고른 학교. 승인되면 회원의 학교로 확정된다. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "university_id", nullable = false)
    private University university;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AcademicStatus academicStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "request_type", nullable = false, length = 20)
    private VerificationType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private VerificationStatus status;

    /** 반려일 때만 채워진다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "reject_reason_code", length = 30)
    private RejectReason rejectReason;

    @Column(name = "reject_reason_memo", length = 500)
    private String rejectMemo;

    /** 심사한 관리자. 심사 전에는 null. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by")
    private User reviewedBy;

    private LocalDateTime reviewedAt;

    @Builder
    private VerificationRequest(
            User user,
            University university,
            AcademicStatus academicStatus,
            VerificationType type) {
        this.type = type == null ? VerificationType.INITIAL : type;
        this.user = user;
        this.university = university;
        this.academicStatus = academicStatus;
        this.status = VerificationStatus.SUBMITTED;
    }

    /** 승인한다. 심사 대기(SUBMITTED) 신청만 처리할 수 있다. */
    public void approve(User reviewer, LocalDateTime at) {
        requireSubmitted();
        this.status = VerificationStatus.APPROVED;
        this.reviewedBy = reviewer;
        this.reviewedAt = at;
    }

    /** 반려한다. 사유 코드는 필수이고 메모는 보충 설명이다. 심사 대기(SUBMITTED) 신청만 처리할 수 있다. */
    public void reject(User reviewer, RejectReason reason, String memo, LocalDateTime at) {
        requireSubmitted();
        this.status = VerificationStatus.REJECTED;
        this.rejectReason = reason;
        this.rejectMemo = memo;
        this.reviewedBy = reviewer;
        this.reviewedAt = at;
    }

    private void requireSubmitted() {
        if (status != VerificationStatus.SUBMITTED) {
            throw new IllegalStateException("이미 처리된 신청입니다: " + status);
        }
    }
}
