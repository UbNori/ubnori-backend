package com.ubnori.auth;

import com.ubnori.auth.dto.AuthResponse;
import com.ubnori.auth.dto.AuthResult;
import com.ubnori.auth.dto.LoginRequest;
import com.ubnori.auth.dto.SignupRequest;
import com.ubnori.auth.dto.SignupResponse;
import com.ubnori.auth.token.RefreshTokenCookies;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "인증")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookies refreshTokenCookies;

    @Operation(summary = "이메일 회원가입", description = "가입 직후 계정 상태는 PENDING_VERIFICATION(학적 인증 전)이다.")
    @SecurityRequirements
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SignupResponse> signup(@Valid @RequestBody SignupRequest request) {
        return ApiResponse.ok(authService.signup(request));
    }

    @Operation(
            summary = "이메일 로그인",
            description = "Access 토큰(30분)은 응답 본문으로, Refresh 토큰(14일)은 HttpOnly 쿠키로 내려간다.")
    @SecurityRequirements
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(
            @Valid @RequestBody LoginRequest request) {
        return withRefreshCookie(authService.login(request));
    }

    @Operation(
            summary = "토큰 재발급",
            description =
                    "쿠키의 Refresh 토큰으로 새 Access·Refresh 토큰을 받는다. 쓴 Refresh 토큰은 폐기된다. 새로고침 후 로그인 상태 복원에도 쓴다.")
    @SecurityRequirements
    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<?>> refresh(
            @CookieValue(name = RefreshTokenCookies.NAME, required = false) String refreshToken) {
        try {
            AuthResult result = authService.refresh(refreshToken);
            return ResponseEntity.ok()
                    .header(
                            HttpHeaders.SET_COOKIE,
                            refreshTokenCookies.issue(result.refreshToken()).toString())
                    .body(ApiResponse.ok(result.response()));
        } catch (BusinessException e) {
            // 쓸 수 없는 토큰이 브라우저에 남아 계속 요청되지 않도록 쿠키를 지운다.
            return ResponseEntity.status(e.getErrorCode().status())
                    .header(HttpHeaders.SET_COOKIE, refreshTokenCookies.clear().toString())
                    .body(ApiResponse.fail(e.getErrorCode(), e.getMessage(), null));
        }
    }

    @Operation(summary = "로그아웃", description = "Refresh 토큰을 폐기하고 쿠키를 지운다. 이미 만료된 상태에서도 호출할 수 있다.")
    @SecurityRequirements
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @CookieValue(name = RefreshTokenCookies.NAME, required = false) String refreshToken) {
        authService.logout(refreshToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookies.clear().toString())
                .body(ApiResponse.ok());
    }

    private ResponseEntity<ApiResponse<AuthResponse>> withRefreshCookie(AuthResult result) {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        refreshTokenCookies.issue(result.refreshToken()).toString())
                .body(ApiResponse.ok(result.response()));
    }
}
