package com.ubnori.realtime;

import com.ubnori.game.engine.GameRuleException;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.GamePresence;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.exception.ErrorCode;
import java.security.Principal;
import java.time.Clock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 대전 요청(던지기·이동·이모티콘)을 받아 규칙 엔진에 맡기고, 결과를 방 전체에 알린다.
 *
 * <ul>
 *   <li>성공한 던지기·이동은 그 판의 두 참가자에게 {@code /topic/games/{id}}로 <b>행동 하나 = 메시지 하나</b>로 간다. 방송은 서비스가 저장
 *       직후 잠금을 쥔 채 내는 이벤트를 {@link GameBroadcaster}가 받아 한다(사람의 행동과 서버의 자동 행동이 같은 길이다). 요청한 사람도 이
 *       방송으로 결과를 받는다.
 *   <li>{@code sync}는 지금 상태 전체({@code SNAPSHOT})를 요청한 사람에게만 {@code /user/queue/snapshot}으로 보낸다.
 *   <li>실패는 요청한 사람에게만 {@code /user/queue/errors}로 간다. 스프링의 STOMP {@code ERROR} 프레임은 연결을 닫으므로 쓰지
 *       않는다.
 * </ul>
 *
 * <p>요청 본문은 바이트로 받아 여기서 직접 읽는다. 스프링이 본문을 바꾸다 실패하면 처리기 밖에서 로그로만 남고 요청한 사람은 아무것도 못 받기 때문이다. 처리는 모두
 * {@link #handle}로 감싸 어떤 예외도 밖으로 나가지 않게 한다. 본문 내용은 로그에 남기지 않는다.
 *
 * <p>연결의 사용자(Principal)가 가진 권한은 CONNECT 때의 값이라, 요청마다 계정 상태를 DB에서 다시 확인한다({@link
 * PlayerAccountCheck}). 참가 여부와 상태 번호 확인은 {@link GameSessionService}가 한다.
 */
@Slf4j
@Controller
class GameEventController {

    private static final String ERRORS = "/queue/errors";
    private static final String SNAPSHOT = "/queue/snapshot";

    private final GameSessionService games;
    private final PlayerAccountCheck accounts;
    private final EmoteCooldown cooldown;
    private final GamePresence presence;
    private final SimpMessagingTemplate template;
    private final ObjectMapper mapper;
    private final Clock clock;

    GameEventController(
            GameSessionService games,
            PlayerAccountCheck accounts,
            EmoteCooldown cooldown,
            GamePresence presence,
            SimpMessagingTemplate template,
            ObjectMapper mapper,
            Clock clock) {
        this.games = games;
        this.accounts = accounts;
        this.cooldown = cooldown;
        this.presence = presence;
        this.template = template;
        this.mapper = mapper;
        this.clock = clock;
    }

    @MessageMapping("/games/{gameId}/throw")
    void throwSticks(
            @DestinationVariable String gameId,
            Principal principal,
            @Payload(required = false) byte[] body) {
        handle(
                "THROW",
                gameId,
                principal,
                () -> {
                    JsonNode request = readObject(body);
                    long seq = requireLong(request, "seq");
                    long userId = userId(principal);
                    accounts.requireActive(userId);
                    games.throwSticks(gameId, userId, seq);
                });
    }

    @MessageMapping("/games/{gameId}/move")
    void move(
            @DestinationVariable String gameId,
            Principal principal,
            @Payload(required = false) byte[] body) {
        handle(
                "MOVE",
                gameId,
                principal,
                () -> {
                    JsonNode request = readObject(body);
                    long seq = requireLong(request, "seq");
                    YutResult result = requireEnum(request, "result", YutResult.class);
                    int pieceId = requireInt(request, "pieceId");
                    long userId = userId(principal);
                    accounts.requireActive(userId);
                    games.move(gameId, userId, seq, result, pieceId);
                });
    }

    @MessageMapping("/games/{gameId}/emote")
    void emote(
            @DestinationVariable String gameId,
            Principal principal,
            @Payload(required = false) byte[] body) {
        handle(
                "EMOTE",
                gameId,
                principal,
                () -> {
                    JsonNode request = readObject(body);
                    Emote emote = requireEnum(request, "emote", Emote.class);
                    long userId = userId(principal);
                    accounts.requireActive(userId);
                    // 참가자가 아니면 여기서 거절되어 쿨다운 키가 만들어지지 않는다.
                    GameSession session = games.get(gameId, userId);
                    int seat = session.seatOf(userId).orElseThrow();
                    if (!cooldown.tryAcquire(gameId, userId)) {
                        throw new BusinessException(GameActionErrorCode.EMOTE_COOLDOWN);
                    }
                    broadcast(gameId, GameMessages.EmotedMessage.of(gameId, seat, emote));
                });
    }

    /**
     * 지금 상태 전체를 요청한 사람에게만 보낸다(처음 입장하거나 재접속했을 때). 상태를 바꾸지 않으므로 잠금을 잡지 않고 한 번 읽어 보낸다. 요청 본문은 읽지 않는다.
     */
    @MessageMapping("/games/{gameId}/sync")
    void sync(@DestinationVariable String gameId, Principal principal) {
        handle(
                "SYNC",
                gameId,
                principal,
                () -> {
                    long userId = userId(principal);
                    accounts.requireActive(userId);
                    GameSession session = games.get(gameId, userId);
                    int seat = session.seatOf(userId).orElseThrow();
                    GameMessages.SnapshotMessage snapshot =
                            GameMessages.SnapshotMessage.of(
                                    session,
                                    seat,
                                    presence.connected(gameId, session.playerIds()),
                                    clock.millis());
                    template.convertAndSendToUser(principal.getName(), SNAPSHOT, snapshot);
                });
    }

    /** 요청 하나를 처리한다. 실패는 요청한 사람에게만 알리고, 예외는 밖으로 던지지 않는다. */
    private void handle(String action, String gameId, Principal principal, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            sendError(principal, gameId, action, classify(e));
        }
    }

    /**
     * 방 전체에 보낸다. 보내지 못해도 상태는 이미 저장됐으므로 요청한 사람에게 실패로 알리지 않는다(알리면 이미 반영된 행동을 다시 하게 만든다). 경고만 남기고,
     * 클라이언트는 다음 요청의 {@code GAME_STATE_STALE}이나 건너뛴 번호로 알아챈다.
     */
    private void broadcast(String gameId, Object message) {
        try {
            template.convertAndSend("/topic/games/" + gameId, message);
        } catch (RuntimeException e) {
            log.warn("대전 방송을 보내지 못했다. gameId={} 원인={}", gameId, e.getClass().getName());
        }
    }

    private void sendError(Principal principal, String gameId, String action, ErrorCode code) {
        if (principal == null) {
            log.warn("사용자 없이 온 대전 요청을 거절했다. action={}", action);
            return;
        }
        try {
            template.convertAndSendToUser(
                    principal.getName(),
                    ERRORS,
                    GameMessages.ErrorMessage.of(gameId, action, code));
        } catch (RuntimeException e) {
            log.warn("대전 오류 알림을 보내지 못했다. action={} 원인={}", action, e.getClass().getName());
        }
    }

    private static ErrorCode classify(RuntimeException e) {
        if (e instanceof InvalidRequestException) {
            return CommonErrorCode.INVALID_INPUT;
        }
        if (e instanceof BusinessException business) {
            return business.getErrorCode();
        }
        if (e instanceof GameRuleException rule) {
            return GameActionErrorCode.of(rule.reason());
        }
        // 본문·메시지에 입력값이 섞일 수 있어 예외 종류만 남긴다.
        log.warn("대전 요청 처리 중 알 수 없는 오류: {}", e.getClass().getName());
        return CommonErrorCode.INTERNAL_ERROR;
    }

    private static long userId(Principal principal) {
        try {
            return Long.parseLong(principal.getName());
        } catch (RuntimeException e) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        }
    }

    // ---- 요청 본문 읽기: 모든 필드가 필수이고, 형식이 맞지 않으면 숫자를 억지로 바꾸지 않고 거절한다 ----

    private JsonNode readObject(byte[] body) {
        // 본문이 비어 있으면 스프링이 null을 넘긴다(required=false). 필수 인자로 두면 스프링이 처리기 밖에서 거절해 요청한 사람이 아무 답도 못
        // 받는다.
        if (body == null || body.length == 0) {
            throw new InvalidRequestException();
        }
        try {
            JsonNode root = mapper.readTree(body);
            if (root == null || !root.isObject()) {
                throw new InvalidRequestException();
            }
            return root;
        } catch (JacksonException e) {
            throw new InvalidRequestException();
        }
    }

    private static long requireLong(JsonNode request, String field) {
        JsonNode node = request.get(field);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new InvalidRequestException();
        }
        return node.longValue();
    }

    private static int requireInt(JsonNode request, String field) {
        JsonNode node = request.get(field);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new InvalidRequestException();
        }
        return node.intValue();
    }

    private static <E extends Enum<E>> E requireEnum(
            JsonNode request, String field, Class<E> type) {
        JsonNode node = request.get(field);
        if (node == null || !node.isString()) {
            throw new InvalidRequestException();
        }
        try {
            return Enum.valueOf(type, node.stringValue());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException();
        }
    }

    /** 요청 본문이 약속한 모양이 아니다. 내용(입력값)은 담지 않는다. */
    private static final class InvalidRequestException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        InvalidRequestException() {
            super("요청 본문이 올바르지 않다", null, false, false);
        }
    }
}
