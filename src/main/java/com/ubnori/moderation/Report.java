package com.ubnori.moderation;

import com.ubnori.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 상대 신고 하나. 처음에는 대기(OPEN)이고, 관리자가 조치하거나 기각하면 끝난다. */
@Getter
@Entity
@Table(name = "report")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Report extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long reporterId;

    @Column(nullable = false, updatable = false)
    private Long targetUserId;

    @Column(nullable = false, updatable = false, length = 36)
    private String gameKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private ReportReason reason;

    @Column(updatable = false, length = 500)
    private String memo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReportStatus status;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private ReportAction action;

    private Long handledBy;

    private LocalDateTime handledAt;

    @Builder
    private Report(
            Long reporterId, Long targetUserId, String gameKey, ReportReason reason, String memo) {
        this.reporterId = reporterId;
        this.targetUserId = targetUserId;
        this.gameKey = gameKey;
        this.reason = reason;
        this.memo = memo;
        this.status = ReportStatus.OPEN;
    }

    /** 조치를 하고 끝낸다. 대기 중인 신고만 가능하다. */
    public void resolve(ReportAction action, Long adminId, LocalDateTime now) {
        handle(ReportStatus.RESOLVED, adminId, now);
        this.action = action;
    }

    /** 조치 없이 끝낸다. 대기 중인 신고만 가능하다. */
    public void dismiss(Long adminId, LocalDateTime now) {
        handle(ReportStatus.DISMISSED, adminId, now);
    }

    private void handle(ReportStatus result, Long adminId, LocalDateTime now) {
        if (status != ReportStatus.OPEN) {
            throw new IllegalStateException("이미 처리한 신고입니다: " + status);
        }
        this.status = result;
        this.handledBy = adminId;
        this.handledAt = now;
    }
}
