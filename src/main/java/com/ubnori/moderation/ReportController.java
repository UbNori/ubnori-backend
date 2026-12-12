package com.ubnori.moderation;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.moderation.dto.CreateReportRequest;
import com.ubnori.moderation.dto.ReportCreatedResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 신고 API. 학적 인증을 마친 회원만 쓴다. */
@RestController
@RequestMapping("/api/reports")
@Tag(name = "신고", description = "같이 둔 상대 신고")
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;

    @Operation(
            summary = "상대 신고",
            description =
                    "같이 둔 끝난 판의 번호로 상대를 신고한다. 한 판에 한 번이며, 없는 판·내가 두지 않은 판은 404, 이미 신고한 판은 409다.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ReportCreatedResponse> create(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateReportRequest request) {
        long id = reportService.submit(Long.parseLong(jwt.getSubject()), request);
        return ApiResponse.ok(new ReportCreatedResponse(id));
    }
}
