package com.ubnori.consent;

import com.ubnori.consent.dto.ConsentRequest;
import com.ubnori.consent.dto.ConsentStatusResponse;
import com.ubnori.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "약관 동의")
@RestController
@RequestMapping("/api/consents")
@RequiredArgsConstructor
public class ConsentController {

    private final ConsentService consentService;

    @Operation(
            summary = "내 동의 현황",
            description =
                    "필수 문서(이용약관, 개인정보처리방침, 증명서 수집·이용)마다 현재 버전과 동의 여부를 준다. 문서 버전이 올라가면 그 문서는 다시 미동의가 된다.")
    @GetMapping("/me")
    public ApiResponse<ConsentStatusResponse> myConsents(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(consentService.status(Long.valueOf(jwt.getSubject())));
    }

    @Operation(
            summary = "필수 약관 동의 저장",
            description =
                    "필수 문서 전체를 현재 버전 그대로 보낸다. 빠지거나 버전이 다르면 INVALID_CONSENT(409)로 거절하고 아무것도 저장하지 않는다."
                            + " 이미 동의한 것을 다시 보내도 안전하다. 응답은 저장 뒤의 동의 현황이다.")
    @PostMapping
    public ApiResponse<ConsentStatusResponse> agree(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ConsentRequest request) {
        return ApiResponse.ok(consentService.agree(Long.valueOf(jwt.getSubject()), request));
    }
}
