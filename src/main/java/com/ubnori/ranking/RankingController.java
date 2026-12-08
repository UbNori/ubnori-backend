package com.ubnori.ranking;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.ranking.dto.UserRankingResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 랭킹 API. 인증을 마친(ACTIVE) 회원만 부를 수 있다. */
@Tag(name = "랭킹")
@RestController
@RequestMapping("/api/rankings")
@RequiredArgsConstructor
public class RankingController {

    static final int MAX_PAGE_SIZE = 50;

    /** 이보다 뒤의 페이지는 있을 수 없다. 막지 않으면 아주 큰 값이 조회 위치 계산을 넘쳐 500이 된다. */
    static final int MAX_PAGE = 100_000;

    private final RankingService service;

    @Operation(
            summary = "개인 랭킹",
            description =
                    "MMR 높은 순. scope는 all(전체, 기본) 또는 school(내 학교)이다. 빠른 대전을 한 판 이상 반영한 회원만 오르며, 동점은 같은 순위다. me는 같은 범위 안의 내 순위이고 아직 대상이 아니면 rank가 null이다. page는 0부터, size는 1~50(기본 20)이다.")
    @GetMapping("/users")
    public ApiResponse<UserRankingResponse> users(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "all")
                    @Pattern(regexp = "all|school", message = "scope는 all 또는 school이어야 합니다.")
                    String scope,
            @RequestParam(defaultValue = "0")
                    @Min(value = 0, message = "page는 0 이상이어야 합니다.")
                    @Max(value = MAX_PAGE, message = "page가 너무 큽니다.")
                    int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "size는 1 이상이어야 합니다.")
                    @Max(value = MAX_PAGE_SIZE, message = "size는 50 이하여야 합니다.")
                    int size) {
        return ApiResponse.ok(
                service.users(
                        Long.parseLong(jwt.getSubject()), scope.equals("school"), page, size));
    }
}
