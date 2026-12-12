package com.ubnori.admin.dto;

import com.ubnori.moderation.ReportAction;
import com.ubnori.moderation.ReportReason;
import com.ubnori.moderation.ReportStatus;
import java.time.Instant;

/**
 * 신고 상세.
 *
 * @param targetSchool 대상의 학교 이름. 없으면 null
 * @param targetReportCount 대상이 지금까지 받은 신고 수(이 신고 포함)
 * @param game 신고한 판. 기록이 없으면 null
 * @param handledByNickname 처리한 관리자. 처리 전이면 null
 */
public record AdminReportDetail(
        Long id,
        ReportReason reason,
        String memo,
        ReportStatus status,
        ReportAction action,
        String reporterNickname,
        ReportedUser target,
        String targetSchool,
        long targetReportCount,
        ReportedGame game,
        String handledByNickname,
        Instant handledAt,
        Instant createdAt) {}
