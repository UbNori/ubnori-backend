package com.ubnori.admin;

import com.ubnori.admin.dto.AdminVerificationDetail;
import com.ubnori.admin.dto.AdminVerificationSummary;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.global.response.PageResponse;
import com.ubnori.verification.VerificationStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
}
