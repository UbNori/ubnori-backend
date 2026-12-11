package com.ubnori.ranking;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.ranking.dto.UniversityRankingResponse;
import com.ubnori.ranking.dto.UserRankingResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;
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
    private final SchoolRankingService schoolRanking;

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

    @Operation(
            summary = "학교 랭킹",
            description =
                    "승률이 높은 학교가 위다. period는 season(이번 시즌, 기본) 또는 week(이번 주)이다. 기록이 있는 모든 학교가 한 번에 오며, 승률과 판 수가 모두 같으면 같은 순위이고 다음 순위는 건너뛴다. 순위 자격(반영 판 수)에 못 미친 학교는 rank가 null이고 뒤에 온다. me는 내 학교의 항목이고 학교가 없거나 기록이 없으면 null이다. 이번 시즌 기록이 아직 없으면 빈 목록이다.")
    @GetMapping("/universities")
    public ApiResponse<UniversityRankingResponse> universities(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "season")
                    @Pattern(regexp = "season|week", message = "period는 season 또는 week이어야 합니다.")
                    String period) {
        return ApiResponse.ok(
                schoolRanking.universities(
                        Long.parseLong(jwt.getSubject()),
                        PeriodKind.valueOf(period.toUpperCase(Locale.ROOT))));
    }
}
