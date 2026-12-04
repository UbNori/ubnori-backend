package com.ubnori.realtime;

import com.ubnori.game.state.GamePresence;
import com.ubnori.game.state.GamePresenceProperties;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import java.security.Principal;
import java.time.Clock;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

/**
 * 판 접속을 추적한다. 연결이 판의 토픽({@code /topic/games/{id}})을 구독하면 접속, 구독을 해제하거나 연결이 끊기면 이탈이다. 기록은
 * Redis({@link GamePresence})에 두고, 이 서버의 연결에 대응하는 기록만 서버 안에서 들고 있다가 주기로 유효 시간을 늘린다. 서버가 죽으면 그 서버
 * 연결의 기록은 유효 시간이 지나 저절로 사라진다.
 *
 * <p>한 회원의 접속 상태가 <b>바뀔 때만</b>({@code JOINED}/{@code LEFT}) 상대에게 {@code PRESENCE}를 방송한다. 탭이 둘이면 둘 다
 * 나가야 이탈이다. 접속 기록을 다루다 실패해도 연결 처리를 막지 않고 경고만 남긴다.
 */
@Slf4j
@Component
class PresenceTracker {

    private static final Pattern GAME_TOPIC =
            Pattern.compile(
                    "^/topic/games/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$");

    /** 이 서버의 구독 하나: 어느 판을 누가. */
    private record Tracked(String gameId, long userId) {}

    /** 연결번호 → (구독번호 → 구독). */
    private final Map<String, Map<String, Tracked>> subscriptions = new ConcurrentHashMap<>();

    /** 접속 기록을 쓰지 못한 구독(연결번호|판 번호). 갱신 주기에 다시 쓴다. */
    private final Set<String> unconfirmed = ConcurrentHashMap.newKeySet();

    private final GamePresence presence;
    private final GamePresenceProperties properties;
    private final GameSessionService games;
    private final SimpMessagingTemplate template;
    private final Clock clock;

    PresenceTracker(
            GamePresence presence,
            GamePresenceProperties properties,
            GameSessionService games,
            SimpMessagingTemplate template,
            Clock clock) {
        this.presence = presence;
        this.properties = properties;
        this.games = games;
        this.template = template;
        this.clock = clock;
    }

    @EventListener
    void onSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        Matcher topic = match(accessor.getDestination());
        Long userId = userId(event.getUser());
        String sessionId = accessor.getSessionId();
        String subscriptionId = accessor.getSubscriptionId();
        if (topic == null || userId == null || sessionId == null || subscriptionId == null) {
            return;
        }
        String gameId = topic.group(1);
        Map<String, Tracked> mine =
                subscriptions.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>());
        boolean alreadyInGame = mine.values().stream().anyMatch(t -> t.gameId().equals(gameId));
        mine.put(subscriptionId, new Tracked(gameId, userId));
        if (!alreadyInGame) {
            join(gameId, userId, sessionId);
        }
    }

    /** 접속 기록을 쓴다. 쓰지 못하면 표시해 두었다가 갱신 주기에 다시 쓴다(안 그러면 접속 중인 사람이 이탈로 처리될 수 있다). */
    private void join(String gameId, long userId, String sessionId) {
        String key = sessionId + "|" + gameId;
        try {
            GamePresence.Change change = presence.join(gameId, userId, sessionId);
            unconfirmed.remove(key);
            changed(gameId, userId, change);
        } catch (RuntimeException e) {
            unconfirmed.add(key);
            log.warn("접속 기록을 쓰지 못했다. 다시 시도한다. gameId={} 원인={}", gameId, e.getClass().getName());
        }
    }

    @EventListener
    void onUnsubscribe(SessionUnsubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        String subscriptionId = accessor.getSubscriptionId();
        Map<String, Tracked> mine = sessionId == null ? null : subscriptions.get(sessionId);
        if (mine == null || subscriptionId == null) {
            return;
        }
        Tracked removed = mine.remove(subscriptionId);
        if (removed != null
                && mine.values().stream().noneMatch(t -> t.gameId().equals(removed.gameId()))) {
            unconfirmed.remove(sessionId + "|" + removed.gameId());
            changed(
                    removed.gameId(),
                    removed.userId(),
                    safely(() -> presence.leave(removed.gameId(), removed.userId(), sessionId)));
        }
    }

    @EventListener
    void onDisconnect(SessionDisconnectEvent event) {
        String sessionId = event.getSessionId();
        Map<String, Tracked> mine = sessionId == null ? null : subscriptions.remove(sessionId);
        if (mine == null) {
            return;
        }
        for (Tracked tracked : new HashSet<>(mine.values())) {
            unconfirmed.remove(sessionId + "|" + tracked.gameId());
            changed(
                    tracked.gameId(),
                    tracked.userId(),
                    safely(() -> presence.leave(tracked.gameId(), tracked.userId(), sessionId)));
        }
    }

    /** 이 서버가 들고 있는 연결 기록의 유효 시간을 늘린다. 서버가 죽으면 이 갱신이 멈춰 기록이 저절로 사라진다. */
    @Scheduled(fixedDelayString = "${ubnori.game.presence.refresh:20s}")
    void refreshAll() {
        for (Map.Entry<String, Map<String, Tracked>> session : subscriptions.entrySet()) {
            Set<Tracked> distinct = new HashSet<>(session.getValue().values());
            for (Tracked tracked : distinct) {
                if (unconfirmed.contains(session.getKey() + "|" + tracked.gameId())) {
                    join(tracked.gameId(), tracked.userId(), session.getKey());
                    continue;
                }
                try {
                    presence.refresh(tracked.gameId(), tracked.userId(), session.getKey());
                } catch (RuntimeException e) {
                    log.warn(
                            "접속 기록을 갱신하지 못했다. gameId={} 원인={}",
                            tracked.gameId(),
                            e.getClass().getName());
                }
            }
        }
    }

    /** 접속 상태가 바뀌었으면 상대에게 알린다. */
    private void changed(String gameId, long userId, GamePresence.Change change) {
        if (change == GamePresence.Change.NONE) {
            return;
        }
        try {
            GameSession session = games.get(gameId, userId);
            int seat = session.seatOf(userId).orElseThrow();
            boolean connected = change == GamePresence.Change.JOINED;
            Long graceDeadline =
                    connected ? null : clock.instant().plus(properties.grace()).toEpochMilli();
            template.convertAndSend(
                    "/topic/games/" + gameId,
                    GameMessages.PresenceMessage.of(gameId, seat, connected, graceDeadline));
        } catch (RuntimeException e) {
            log.warn("접속 상태 방송을 보내지 못했다. gameId={} 원인={}", gameId, e.getClass().getName());
        }
    }

    private static GamePresence.Change safely(
            java.util.function.Supplier<GamePresence.Change> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            log.warn("접속 기록을 쓰지 못했다. 원인={}", e.getClass().getName());
            return GamePresence.Change.NONE;
        }
    }

    private static Matcher match(String destination) {
        if (destination == null) {
            return null;
        }
        Matcher matcher = GAME_TOPIC.matcher(destination);
        return matcher.matches() ? matcher : null;
    }

    private static Long userId(Principal user) {
        if (user == null) {
            return null;
        }
        try {
            return Long.parseLong(user.getName());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
