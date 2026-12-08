package com.ubnori.game.record;

import com.ubnori.game.record.dto.GameDetailResponse;
import com.ubnori.game.record.dto.GameSummaryResponse;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.global.response.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 끝난 판 조회 API. 인증을 마친(ACTIVE) 회원만 부를 수 있다. */
@Tag(name = "게임 기록")
@RestController
@RequestMapping("/api/games")
@RequiredArgsConstructor
public class GameRecordController {

    static final int MAX_PAGE_SIZE = 50;

    /** 이보다 뒤의 페이지는 있을 수 없다. 막지 않으면 아주 큰 값이 조회 위치 계산을 넘쳐 500이 된다. */
    static final int MAX_PAGE = 100_000;

    private final GameRecordQueryService service;

    @Operation(summary = "내 전적", description = "최근에 끝난 판부터 준다. page는 0부터, size는 1~50(기본 20)이다.")
    @GetMapping("/me")
    public ApiResponse<PageResponse<GameSummaryResponse>> mine(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0")
                    @Min(value = 0, message = "page는 0 이상이어야 합니다.")
                    @Max(value = MAX_PAGE, message = "page가 너무 큽니다.")
                    int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "size는 1 이상이어야 합니다.")
                    @Max(value = MAX_PAGE_SIZE, message = "size는 50 이하여야 합니다.")
                    int size) {
        return ApiResponse.ok(service.mine(Long.parseLong(jwt.getSubject()), page, size));
    }

    @Operation(
            summary = "끝난 판 상세",
            description =
                    "결과와 수 기록. 그 판을 둔 두 사람만 볼 수 있고, 남의 판·없는 판·진행 중인 판은 모두 404(GAME_NOT_FOUND)다. 판이 끝난 직후에는 저장되기 전이라 잠깐 404일 수 있으니 조금 뒤 다시 부른다.")
    @GetMapping("/{gameId}")
    public ApiResponse<GameDetailResponse> detail(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String gameId) {
        return ApiResponse.ok(service.detail(gameId, Long.parseLong(jwt.getSubject())));
    }
}
