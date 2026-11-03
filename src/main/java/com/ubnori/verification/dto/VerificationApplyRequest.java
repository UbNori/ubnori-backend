package com.ubnori.verification.dto;

import com.ubnori.user.AcademicStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 학적 인증 신청. 서류 종류(재학·휴학·졸업증명서)는 신청자가 학적 상태에 맞는 파일을 올리고, 맞는지는 관리자가 심사에서 확인한다(서버는 파일 내용을 읽지 않는다).
 *
 * @param documentKeys 업로드 URL 발급 때 받은 파일 키. 1~3개(예: 졸업증명서와 학위증명서)
 */
public record VerificationApplyRequest(
        @NotNull(message = "학교를 선택해 주세요.") Long universityId,
        @NotNull(message = "학적 상태를 선택해 주세요.") AcademicStatus academicStatus,
        @NotEmpty(message = "증명서를 올려 주세요.") @Size(max = 3, message = "증명서는 최대 3개까지 올릴 수 있습니다.")
                List<@NotBlank(message = "파일 키가 비어 있습니다.") String> documentKeys) {}
