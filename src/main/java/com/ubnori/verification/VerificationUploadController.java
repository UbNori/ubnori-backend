package com.ubnori.verification;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.verification.dto.UploadUrlRequest;
import com.ubnori.verification.dto.UploadUrlResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "학적 인증")
@RestController
@RequestMapping("/api/verifications")
@RequiredArgsConstructor
public class VerificationUploadController {

    private final VerificationUploadService uploadService;

    @Operation(
            summary = "증명서 업로드 URL 발급",
            description =
                    "PDF·JPG·PNG, 10MB 이하 파일을 S3에 직접 올릴 수 있는 서명된 URL을 준다(5분간 유효). 응답의 uploadUrl로 PUT 요청을"
                            + " 보내되 headers의 값을 그대로 실어야 한다. 올린 뒤 key를 인증 신청에 담아 보낸다. 정지되지 않은 로그인 회원이면 된다.")
    @PostMapping("/upload-url")
    public ApiResponse<UploadUrlResponse> issueUploadUrl(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UploadUrlRequest request) {
        return ApiResponse.ok(
                uploadService.issueUploadUrl(Long.valueOf(jwt.getSubject()), request));
    }
}
