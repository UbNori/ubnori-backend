package com.ubnori.match;

import com.ubnori.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "빠른 대전")
@RestController
@RequestMapping("/api/matches/queue")
@RequiredArgsConstructor
public class MatchController {

    private final MatchService matchService;

    @Operation(
            summary = "빠른 대전 줄에 서기",
            description =
                    "MMR이 비슷한 다른 학교 회원과 짝을 지어 판을 바로 시작한다. 이미 줄에 서 있으면 아무것도 바꾸지 않고 지금 상태를 돌려준다(처음 선 시각이 이어진다). 서자마자 짝이 맞으면 MATCHED이다. 이미 진행 중인 판이 있으면 409(MATCH_ALREADY_IN_GAME). 순서: 웹소켓 연결 → /user/queue/match 구독 → 이 API. 짝이 지어지면 같은 내용을 MATCH_FOUND로도 보내지만 놓칠 수 있으므로 GET으로 확인할 수 있다. 연결이 끊기면 줄에서 빠진다.")
    @PostMapping
    public ApiResponse<MatchStatus> enqueue(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(matchService.enqueue(Long.valueOf(jwt.getSubject())));
    }

    @Operation(
            summary = "빠른 대전 줄에서 나오기",
            description =
                    "줄에서 나온 뒤의 상태를 돌려준다. 줄에 없었어도 오류가 아니다(NONE). 이미 짝이 지어진 뒤였다면 MATCHED를 돌려주므로, 취소가 늦었는지 알 수 있다.")
    @DeleteMapping
    public ApiResponse<MatchStatus> cancel(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(matchService.cancel(Long.valueOf(jwt.getSubject())));
    }

    @Operation(
            summary = "빠른 대전 상태",
            description =
                    "NONE(줄에 없음), WAITING(기다리는 중, waitedSeconds), MATCHED(판이 있음, match). MATCH_FOUND를 놓쳤을 때 몇 초마다 확인하는 용도로도 쓴다.")
    @GetMapping
    public ApiResponse<MatchStatus> status(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(matchService.status(Long.valueOf(jwt.getSubject())));
    }
}
