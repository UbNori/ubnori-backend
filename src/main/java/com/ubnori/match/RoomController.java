package com.ubnori.match;

import com.ubnori.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "친선전 방")
@RestController
@RequestMapping("/api/rooms")
@RequiredArgsConstructor
public class RoomController {

    private final RoomService roomService;

    @Operation(
            summary = "친선전 방 만들기",
            description =
                    "초대 코드(6자)가 붙은 방을 만든다. 코드를 받은 사람이 입장하면 판이 바로 시작된다(랭킹에 반영하지 않는다). 방은 10분 뒤 사라지며, 방장이 연결을 끊어도 그때까지 남는다. 이미 방이 있으면 이전 방은 닫히고 새 방이 열린다. 판 중이면 409(ROOM_ALREADY_IN_GAME), 빠른 대전 줄에 서 있으면 409(ROOM_IN_QUEUE). 순서: 웹소켓 연결 → /user/queue/match 구독 → 이 API. 손님이 입장하면 MATCH_FOUND(mode=FRIENDLY)를 보내지만 놓칠 수 있으므로 GET /mine으로 확인할 수 있다.")
    @PostMapping
    public ApiResponse<RoomStatus> create(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(roomService.create(Long.valueOf(jwt.getSubject())));
    }

    @Operation(
            summary = "친선전 방 입장",
            description =
                    "초대 코드로 입장하면 판이 바로 시작되고, 방장과 입장한 사람 모두에게 MATCH_FOUND를 보낸다. 코드는 대소문자·공백을 가리지 않는다. 없는·만료된·이미 시작된·형식이 틀린 코드는 모두 404(ROOM_NOT_FOUND)로 같다. 자기 방이면 409(ROOM_OWN_ROOM), 판 중이면 409(ROOM_ALREADY_IN_GAME), 줄에 서 있으면 409(ROOM_IN_QUEUE), 자기 방이 있으면 409(ROOM_HAS_ROOM).")
    @PostMapping("/{code}/join")
    public ApiResponse<RoomStatus> join(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        return ApiResponse.ok(roomService.join(Long.valueOf(jwt.getSubject()), code));
    }

    @Operation(
            summary = "친선전 방 닫기",
            description =
                    "내 방을 닫은 뒤의 상태를 돌려준다. 방이 없었어도 오류가 아니다(NONE). 이미 손님이 입장한 뒤였다면 MATCHED를 돌려주므로, 취소가 늦었는지 알 수 있다.")
    @DeleteMapping("/mine")
    public ApiResponse<RoomStatus> cancel(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(roomService.cancel(Long.valueOf(jwt.getSubject())));
    }

    @Operation(
            summary = "내 친선전 방 상태",
            description =
                    "NONE(방 없음), OPEN(손님을 기다리는 중, code·expiresInSeconds), MATCHED(판이 있음, match). MATCH_FOUND를 놓쳤을 때 몇 초마다 확인하는 용도로도 쓴다.")
    @GetMapping("/mine")
    public ApiResponse<RoomStatus> status(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(roomService.status(Long.valueOf(jwt.getSubject())));
    }
}
