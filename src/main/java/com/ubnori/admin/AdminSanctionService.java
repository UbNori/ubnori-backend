package com.ubnori.admin;

import com.ubnori.admin.dto.AdminReportDetail;
import com.ubnori.admin.dto.ReportedUser;
import com.ubnori.admin.dto.ResolveAction;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.time.Times;
import com.ubnori.moderation.ModerationErrorCode;
import com.ubnori.moderation.Report;
import com.ubnori.moderation.ReportAction;
import com.ubnori.moderation.ReportRepository;
import com.ubnori.moderation.ReportStatus;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.user.TemporaryNickname;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.user.UserSuspendedEvent;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 신고 처리와 회원 제재.
 *
 * <p>잠그는 순서는 신고 행 → 대상 회원 행이다. 회원 행은 잠그기 전에 읽지 않는다. 게임 결과 저장처럼 같은 행을 고치는 트랜잭션이 끝난 뒤의 값을 읽어야 서로의 변경을
 * 덮지 않는다.
 */
@Service
@RequiredArgsConstructor
public class AdminSanctionService {

    private static final String TARGET_USER = "USER";
    private static final String TARGET_REPORT = "REPORT";

    private final ReportRepository reports;
    private final UserRepository users;
    private final AdminAuditLogRepository auditLogs;
    private final AdminReportService reportQueries;
    private final ApplicationEventPublisher events;

    @Transactional
    public AdminReportDetail resolve(
            Long adminId, Long reportId, ResolveAction action, String ipAddress) {
        Report report =
                reports.findByIdForUpdate(reportId)
                        .orElseThrow(
                                () -> new BusinessException(ModerationErrorCode.REPORT_NOT_FOUND));
        if (report.getStatus() != ReportStatus.OPEN) {
            throw new BusinessException(ModerationErrorCode.REPORT_ALREADY_HANDLED);
        }
        switch (action) {
            case SUSPEND -> suspend(report, adminId, ipAddress);
            case RESET_NICKNAME -> resetNickname(report, adminId, ipAddress);
            case DISMISS -> {
                report.dismiss(adminId, Times.now());
                audit(
                        adminId,
                        AuditAction.DISMISS_REPORT,
                        TARGET_REPORT,
                        report.getId(),
                        "report=" + report.getId(),
                        ipAddress);
            }
        }
        return reportQueries.detailOf(report);
    }

    /** 정지를 풀고 정지 전 상태로 돌려놓는다. */
    @Transactional
    public ReportedUser unsuspend(Long adminId, Long userId, String ipAddress) {
        User user = lock(userId);
        if (user.getAccountStatus() != AccountStatus.SUSPENDED) {
            throw new BusinessException(ModerationErrorCode.USER_NOT_SUSPENDED);
        }
        user.unsuspend();
        audit(adminId, AuditAction.UNSUSPEND_USER, TARGET_USER, userId, null, ipAddress);
        return ReportedUser.from(user);
    }

    private void suspend(Report report, Long adminId, String ipAddress) {
        User target = sanctionTarget(report);
        boolean changed = target.suspend();
        report.resolve(ReportAction.SUSPEND, adminId, Times.now());
        audit(
                adminId,
                AuditAction.SUSPEND_USER,
                TARGET_USER,
                target.getId(),
                "report=" + report.getId() + (changed ? "" : " (이미 정지)"),
                ipAddress);
        if (changed) {
            events.publishEvent(new UserSuspendedEvent(target.getId()));
        }
    }

    private void resetNickname(Report report, Long adminId, String ipAddress) {
        User target = sanctionTarget(report);
        String before = target.getNickname();
        String after = TemporaryNickname.next(ThreadLocalRandom.current(), users::existsByNickname);
        target.resetNickname(after);
        report.resolve(ReportAction.RESET_NICKNAME, adminId, Times.now());
        audit(
                adminId,
                AuditAction.RESET_NICKNAME,
                TARGET_USER,
                target.getId(),
                "report=%d nickname: %s → %s".formatted(report.getId(), before, after),
                ipAddress);
    }

    private User sanctionTarget(Report report) {
        User target = lock(report.getTargetUserId());
        if (target.getRole() == Role.ADMIN) {
            throw new BusinessException(ModerationErrorCode.CANNOT_SANCTION_ADMIN);
        }
        if (target.getAccountStatus() == AccountStatus.WITHDRAWN) {
            throw new BusinessException(ModerationErrorCode.TARGET_WITHDRAWN);
        }
        return target;
    }

    private User lock(Long userId) {
        return users.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(ModerationErrorCode.USER_NOT_FOUND));
    }

    private void audit(
            Long adminId,
            AuditAction action,
            String targetType,
            Long targetId,
            String detail,
            String ipAddress) {
        auditLogs.save(
                AdminAuditLog.builder()
                        .admin(users.getReferenceById(adminId))
                        .action(action)
                        .targetType(targetType)
                        .targetId(targetId)
                        .detail(detail)
                        .ipAddress(ipAddress)
                        .build());
    }
}
