package com.ubnori.admin.dto;

import com.ubnori.verification.RejectReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 반려 요청.
 *
 * @param reason 반려 사유 코드
 * @param memo 보충 설명(최대 500자). 사유가 {@code OTHER}(기타)일 때는 필수이다.
 */
@MemoRequiredForOther
public record RejectVerificationRequest(
        @NotNull(message = "반려 사유를 선택해 주세요.") RejectReason reason,
        @Size(max = 500, message = "설명은 500자 이하여야 합니다.") String memo) {}
