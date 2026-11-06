package com.ubnori.auth.mfa;

import com.ubnori.auth.dto.AuthResponse;
import com.ubnori.auth.dto.AuthResult;
import com.ubnori.auth.dto.MfaCodeRequest;
import com.ubnori.auth.dto.MfaSetupResponse;
import com.ubnori.auth.token.RefreshTokenCookies;
import com.ubnori.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 2단계 인증. 로그인한 ACTIVE 관리자만 쓸 수 있고, 2단계 인증을 아직 마치지 않았어도 부를 수 있다(이 API로 마치는 것이므로). 일반 회원은 403이다.
 */
@Tag(name = "관리자 2단계 인증")
@RestController
@RequestMapping("/api/auth/mfa")
@RequiredArgsConstructor
public class MfaController {

    private final MfaService mfaService;
    private final RefreshTokenCookies refreshTokenCookies;

    @Operation(
            summary = "2단계 인증 등록 시작",
            description =
                    "새 비밀키를 만들어 인증 앱에 넣을 정보(otpauthUri, secret)를 준다. otpauthUri를 QR로 그려 앱으로 읽게 한다. 앱에 나온 코드를 /enable로 확인해야 등록이 끝난다. 이미 등록을 마쳤으면 409이다.")
    @PostMapping("/setup")
    public ApiResponse<MfaSetupResponse> setup(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(mfaService.setup(Long.valueOf(jwt.getSubject())));
    }

    @Operation(
            summary = "2단계 인증 등록 완료",
            description =
                    "앱에 나온 6자리 코드로 등록을 마친다. 성공하면 이 로그인이 2단계 인증을 마친 것이 되어 새 Access 토큰(mfa 표시)과 Refresh 쿠키를 준다. 틀리면 400, 여러 번 틀리면 429이다.")
    @PostMapping("/enable")
    public ResponseEntity<ApiResponse<AuthResponse>> enable(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody MfaCodeRequest request,
            @CookieValue(name = RefreshTokenCookies.NAME, required = false) String refreshToken,
            HttpServletRequest http) {
        return withRefreshCookie(
                mfaService.enable(
                        Long.valueOf(jwt.getSubject()),
                        request.code(),
                        refreshToken,
                        http.getRemoteAddr()));
    }

    @Operation(
            summary = "2단계 인증 코드 확인",
            description =
                    "로그인한 관리자가 앱의 6자리 코드를 입력한다. 성공하면 이 로그인이 2단계 인증을 마친 것이 되어(12시간) 관리자 API가 열리고, 새 Access 토큰(mfa 표시)과 Refresh 쿠키를 준다. 같은 코드는 다시 쓸 수 없고, 틀리면 400, 여러 번 틀리면 429이다. 등록을 하지 않았으면 403 MFA_SETUP_REQUIRED이다.")
    @PostMapping("/verify")
    public ResponseEntity<ApiResponse<AuthResponse>> verify(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody MfaCodeRequest request,
            @CookieValue(name = RefreshTokenCookies.NAME, required = false) String refreshToken,
            HttpServletRequest http) {
        return withRefreshCookie(
                mfaService.verify(
                        Long.valueOf(jwt.getSubject()),
                        request.code(),
                        refreshToken,
                        http.getRemoteAddr()));
    }

    private ResponseEntity<ApiResponse<AuthResponse>> withRefreshCookie(AuthResult result) {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        refreshTokenCookies.issue(result.refreshToken()).toString())
                .body(ApiResponse.ok(result.response()));
    }
}
