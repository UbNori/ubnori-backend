package com.ubnori.verification;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.verification.dto.VerificationApplyRequest;
import com.ubnori.verification.dto.VerificationStatusResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "학적 인증")
@RestController
@RequestMapping("/api/verifications")
@RequiredArgsConstructor
public class VerificationController {

    private final VerificationService verificationService;

    @Operation(
            summary = "학적 인증 신청",
            description =
                    "학교, 학적 상태(재학·휴학·졸업), 업로드한 증명서 파일 키(1~3개)로 신청한다. 인증 전이거나 반려된 회원이 신청하면 계정이 심사"
                            + " 중(UNDER_REVIEW)이 된다(반려 후에는 새로 올려 다시 신청). 인증을 마친 회원은 학적 상태 변경을 신청할 수"
                            + " 있다: 학교는 지금 학교여야 하고, 상태는 지금과 달라야 하며, 계정은 ACTIVE를 유지한다.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VerificationStatusResponse> apply(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody VerificationApplyRequest request) {
        return ApiResponse.ok(verificationService.apply(Long.valueOf(jwt.getSubject()), request));
    }

    @Operation(
            summary = "내 학적 인증 현황",
            description =
                    "계정 상태, 지금 인증된 학교·학적 상태(current, 인증 전이면 null), 가장 최근 신청(종류, 학교, 학적 상태, 신청·심사 시각,"
                            + " 반려 사유)을 준다. 한 번도 신청하지 않았으면 request가 null이다.")
    @GetMapping("/me")
    public ApiResponse<VerificationStatusResponse> myStatus(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(verificationService.myStatus(Long.valueOf(jwt.getSubject())));
    }
}
