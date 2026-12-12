package com.ubnori.moderation;

import com.ubnori.game.record.GamePlayerRecord;
import com.ubnori.game.record.GamePlayerRecordRepository;
import com.ubnori.game.record.GameRecordRepository;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.moderation.dto.CreateReportRequest;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/** 같이 둔 상대를 신고한다. 끝나고 저장된 판만 신고할 수 있다. */
@Service
@RequiredArgsConstructor
public class ReportService {

    private final ReportRepository reports;
    private final GameRecordRepository games;
    private final GamePlayerRecordRepository players;

    /** 트랜잭션 없이 부른다. 저장 하나가 곧 트랜잭션이라, 유일 제약 위반을 여기서 409로 바꿀 수 있다. */
    public long submit(long reporterId, CreateReportRequest request) {
        long targetId = opponent(reporterId, request.gameId());
        if (reports.existsByReporterIdAndGameKey(reporterId, request.gameId())) {
            throw new BusinessException(ModerationErrorCode.REPORT_ALREADY_SUBMITTED);
        }
        try {
            return reports.saveAndFlush(
                            Report.builder()
                                    .reporterId(reporterId)
                                    .targetUserId(targetId)
                                    .gameKey(request.gameId())
                                    .reason(request.reason())
                                    .memo(trimmed(request.memo()))
                                    .build())
                    .getId();
        } catch (DataIntegrityViolationException e) {
            // 같은 신고를 동시에 눌러 앞의 확인을 함께 통과한 경우. 유일 제약이 하나만 남긴다.
            throw new BusinessException(ModerationErrorCode.REPORT_ALREADY_SUBMITTED);
        }
    }

    private long opponent(long reporterId, String gameKey) {
        List<GamePlayerRecord> seats =
                games.findByGameKey(gameKey)
                        .map(game -> players.findByGameIdInOrderBySeat(List.of(game.getId())))
                        .orElse(List.of());
        if (seats.stream().noneMatch(seat -> seat.getUserId() == reporterId)) {
            throw new BusinessException(ModerationErrorCode.REPORT_GAME_NOT_FOUND);
        }
        return seats.stream()
                .map(GamePlayerRecord::getUserId)
                .filter(userId -> userId != reporterId)
                .findFirst()
                .orElseThrow(
                        () -> new BusinessException(ModerationErrorCode.REPORT_GAME_NOT_FOUND));
    }

    private static String trimmed(String memo) {
        return memo == null || memo.isBlank() ? null : memo.strip();
    }
}
