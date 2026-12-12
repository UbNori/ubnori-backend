package com.ubnori.admin;

import com.ubnori.admin.dto.ReportedUser;
import com.ubnori.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 회원 제재 API. 2단계 인증까지 마친 ADMIN만 쓴다(보안 설정). */
@RestController
@RequestMapping("/api/admin/users")
@Tag(name = "관리자 회원 관리", description = "정지 해제(ADMIN 전용)")
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminSanctionService service;

    @Operation(summary = "정지 해제", description = "정지 전 상태로 돌려놓는다. 정지된 회원이 아니면 409다.")
    @PostMapping("/{userId}/unsuspend")
    public ApiResponse<ReportedUser> unsuspend(
            @PathVariable Long userId,
            @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest request) {
        return ApiResponse.ok(
                service.unsuspend(Long.valueOf(jwt.getSubject()), userId, request.getRemoteAddr()));
    }
}
