package com.ubnori.moderation.dto;

import com.ubnori.moderation.ReportReason;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 신고 요청. 상대가 누구인지는 서버가 판 기록에서 찾는다.
 *
 * @param gameId 같이 둔 판의 번호
 * @param reason 신고 사유
 * @param memo 보충 설명(최대 500자). 사유가 {@code OTHER}(기타)일 때는 필수이다.
 */
@MemoRequiredForOtherReport
public record CreateReportRequest(
        @NotBlank(message = "신고할 판을 알려 주세요.") String gameId,
        @NotNull(message = "신고 사유를 선택해 주세요.") ReportReason reason,
        @Size(max = 500, message = "설명은 500자 이하여야 합니다.") String memo) {}
