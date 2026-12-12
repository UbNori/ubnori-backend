package com.ubnori.admin.dto;

import com.ubnori.global.time.Times;
import com.ubnori.moderation.Report;
import com.ubnori.moderation.ReportAction;
import com.ubnori.moderation.ReportReason;
import com.ubnori.moderation.ReportStatus;
import com.ubnori.user.User;
import java.time.Instant;

/** 신고 목록의 한 줄. 설명(memo)은 상세에서 본다. */
public record AdminReportSummary(
        Long id,
        ReportReason reason,
        ReportStatus status,
        ReportAction action,
        String reporterNickname,
        ReportedUser target,
        Instant createdAt) {

    public static AdminReportSummary of(Report report, User reporter, User target) {
        return new AdminReportSummary(
                report.getId(),
                report.getReason(),
                report.getStatus(),
                report.getAction(),
                reporter.getNickname(),
                ReportedUser.from(target),
                Times.toInstant(report.getCreatedAt()));
    }
}
