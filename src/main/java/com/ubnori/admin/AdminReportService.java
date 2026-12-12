package com.ubnori.admin;

import com.ubnori.admin.dto.AdminReportDetail;
import com.ubnori.admin.dto.AdminReportSummary;
import com.ubnori.admin.dto.ReportedGame;
import com.ubnori.admin.dto.ReportedUser;
import com.ubnori.game.record.GameRecordRepository;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.response.PageResponse;
import com.ubnori.global.time.Times;
import com.ubnori.moderation.ModerationErrorCode;
import com.ubnori.moderation.Report;
import com.ubnori.moderation.ReportRepository;
import com.ubnori.moderation.ReportStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 신고 목록·상세. */
@Service
@RequiredArgsConstructor
public class AdminReportService {

    private final ReportRepository reports;
    private final UserRepository users;
    private final GameRecordRepository games;

    /** 상태별 신고. 먼저 들어온 것부터. */
    @Transactional(readOnly = true)
    public PageResponse<AdminReportSummary> list(ReportStatus status, int page, int size) {
        Page<Report> found =
                reports.findByStatus(
                        status, PageRequest.of(page, size, Sort.by("createdAt", "id").ascending()));
        // 한 페이지에 나오는 회원을 한 번에 읽는다
        Map<Long, User> members =
                users
                        .findAllById(
                                found.stream()
                                        .flatMap(
                                                r ->
                                                        Stream.of(
                                                                r.getReporterId(),
                                                                r.getTargetUserId()))
                                        .distinct()
                                        .toList())
                        .stream()
                        .collect(Collectors.toMap(User::getId, Function.identity()));
        return PageResponse.of(
                found,
                r ->
                        AdminReportSummary.of(
                                r,
                                members.get(r.getReporterId()),
                                members.get(r.getTargetUserId())));
    }

    @Transactional(readOnly = true)
    public AdminReportDetail detail(Long id) {
        return detailOf(
                reports.findById(id)
                        .orElseThrow(
                                () -> new BusinessException(ModerationErrorCode.REPORT_NOT_FOUND)));
    }

    /** 처리한 직후의 응답에도 쓴다. 트랜잭션 안에서 부른다. */
    AdminReportDetail detailOf(Report report) {
        User target = users.findById(report.getTargetUserId()).orElseThrow();
        return new AdminReportDetail(
                report.getId(),
                report.getReason(),
                report.getMemo(),
                report.getStatus(),
                report.getAction(),
                nickname(report.getReporterId()),
                ReportedUser.from(target),
                target.getUniversity() == null ? null : target.getUniversity().getName(),
                reports.countByTargetUserId(target.getId()),
                games.findByGameKey(report.getGameKey()).map(ReportedGame::from).orElse(null),
                report.getHandledBy() == null ? null : nickname(report.getHandledBy()),
                Times.toInstant(report.getHandledAt()),
                Times.toInstant(report.getCreatedAt()));
    }

    private String nickname(Long userId) {
        return users.findById(userId).map(User::getNickname).orElse(null);
    }
}
