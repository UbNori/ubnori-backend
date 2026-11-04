package com.ubnori.admin;

import com.ubnori.admin.dto.AdminVerificationDetail;
import com.ubnori.admin.dto.AdminVerificationSummary;
import com.ubnori.admin.dto.DocumentViewUrlResponse;
import com.ubnori.admin.dto.RejectVerificationRequest;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.global.response.PageResponse;
import com.ubnori.verification.VerificationStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 학적 인증 심사 화면용 조회 API. {@code /api/admin/**}이라 ACTIVE 상태의 관리자만 부를 수 있다. */
@Tag(name = "관리자 - 학적 인증 심사")
@RestController
@RequestMapping("/api/admin/verifications")
@RequiredArgsConstructor
public class AdminVerificationController {

    static final int MAX_PAGE_SIZE = 50;

    private final AdminVerificationService service;
    private final AdminDocumentService documentService;
    private final AdminReviewService reviewService;

    @Operation(
            summary = "심사 신청 목록",
            description =
                    "오래된 신청부터 준다. status로 거르고(기본 SUBMITTED = 심사 대기), page는 0부터, size는 1~50(기본 20)이다.")
    @GetMapping
    public ApiResponse<PageResponse<AdminVerificationSummary>> list(
            @RequestParam(defaultValue = "SUBMITTED") VerificationStatus status,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page는 0 이상이어야 합니다.")
                    int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "size는 1 이상이어야 합니다.")
                    @Max(value = MAX_PAGE_SIZE, message = "size는 50 이하여야 합니다.")
                    int size) {
        return ApiResponse.ok(service.list(status, page, size));
    }

    @Operation(
            summary = "심사 신청 상세",
            description = "신청자 정보, 선택한 학교·학적 상태, 올린 증명서 목록. 증명서 파일은 열람용 URL(별도 API)로 본다.")
    @GetMapping("/{id}")
    public ApiResponse<AdminVerificationDetail> detail(@PathVariable Long id) {
        return ApiResponse.ok(service.detail(id));
    }

    @Operation(
            summary = "증명서 열람 링크 발급",
            description =
                    "증명서를 볼 수 있는 임시 링크(5분간 유효)를 준다. **발급할 때마다 열람 기록(관리자, IP, 시각)이 남는다.** 링크가 만료되면 다시"
                            + " 발급받는다. 이미 파기한 파일은 410, 신청과 맞지 않는 문서 번호는 404이다.")
    @GetMapping("/{id}/documents/{documentId}")
    public ResponseEntity<ApiResponse<DocumentViewUrlResponse>> documentViewUrl(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Long id,
            @PathVariable Long documentId,
            HttpServletRequest request) {
        DocumentViewUrlResponse body =
                documentService.issueViewUrl(
                        Long.valueOf(jwt.getSubject()), id, documentId, request.getRemoteAddr());
        // 임시 링크가 브라우저나 중간 캐시에 남지 않게 한다.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(body));
    }

    @Operation(
            summary = "학적 인증 승인",
            description =
                    "심사 대기 신청을 승인한다. 신청한 학교·학적 상태가 회원 정보로 확정되고 계정이 ACTIVE가 된다. 이미 처리된 신청이면 409"
                            + " `VERIFICATION_ALREADY_REVIEWED`, 신청자의 계정 상태가 심사 중이 아니면 409 `APPLICANT_NOT_UNDER_REVIEW`이다.")
    @PostMapping("/{id}/approve")
    public ApiResponse<AdminVerificationDetail> approve(
            @AuthenticationPrincipal Jwt jwt, @PathVariable Long id, HttpServletRequest request) {
        return ApiResponse.ok(
                reviewService.approve(Long.valueOf(jwt.getSubject()), id, request.getRemoteAddr()));
    }

    @Operation(
            summary = "학적 인증 반려",
            description =
                    "심사 대기 신청을 반려한다. reason은 UNREADABLE(판독 불가), SCHOOL_MISMATCH(학교 불일치), WRONG_DOCUMENT_TYPE(서류 종류"
                            + " 오류), ISSUE_DATE_EXPIRED(발급일 만료), SUSPECTED_FORGERY(위·변조 의심), OTHER(기타) 중 하나이고, OTHER일 때는 memo가"
                            + " 필수이다. 반려된 회원은 다시 신청할 수 있다.")
    @PostMapping("/{id}/reject")
    public ApiResponse<AdminVerificationDetail> reject(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Long id,
            @Valid @RequestBody RejectVerificationRequest body,
            HttpServletRequest request) {
        return ApiResponse.ok(
                reviewService.reject(
                        Long.valueOf(jwt.getSubject()),
                        id,
                        body.reason(),
                        body.memo(),
                        request.getRemoteAddr()));
    }
}
