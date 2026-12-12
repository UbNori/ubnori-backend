package com.ubnori.admin;

import com.ubnori.admin.dto.AdminReportDetail;
import com.ubnori.admin.dto.AdminReportSummary;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.global.response.PageResponse;
import com.ubnori.moderation.ReportStatus;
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

/** 신고 처리 API. 2단계 인증까지 마친 ADMIN만 쓴다(보안 설정). */
@RestController
@RequestMapping("/api/admin/reports")
@Tag(name = "관리자 신고 처리", description = "신고 목록·상세·처리(ADMIN 전용)")
@RequiredArgsConstructor
public class AdminReportController {

    static final int MAX_PAGE_SIZE = 50;
    static final int MAX_PAGE = 100_000;

    private final AdminReportService service;

    @Operation(
            summary = "신고 목록",
            description = "상태별(기본: 대기) 신고를 먼저 들어온 순으로 준다. page는 0부터, size는 1~50(기본 20).")
    @GetMapping
    public ApiResponse<PageResponse<AdminReportSummary>> list(
            @RequestParam(defaultValue = "OPEN") ReportStatus status,
            @RequestParam(defaultValue = "0")
                    @Min(value = 0, message = "page는 0 이상이어야 합니다.")
                    @Max(value = MAX_PAGE, message = "page가 너무 큽니다.")
                    int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "size는 1 이상이어야 합니다.")
                    @Max(value = MAX_PAGE_SIZE, message = "size는 50 이하여야 합니다.")
                    int size) {
        return ApiResponse.ok(service.list(status, page, size));
    }

    @Operation(summary = "신고 상세", description = "설명, 신고한 판, 대상의 학교·받은 신고 수, 처리 결과를 준다.")
    @GetMapping("/{id}")
    public ApiResponse<AdminReportDetail> detail(@PathVariable Long id) {
        return ApiResponse.ok(service.detail(id));
    }
}
