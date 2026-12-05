package com.ubnori.realtime;

import com.ubnori.match.MatchService;
import java.security.Principal;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * 매칭 줄에 선 사람이 아직 연결돼 있는지 지킨다. 이 서버가 들고 있는 연결의 회원을 기억하고, 주기로 그 회원들의 줄 항목 유효 시간을 늘린다. 회원의 마지막 연결이 끊기면
 * 줄에서 뺀다. 서버가 죽으면 갱신이 멈춰 항목이 저절로 사라진다(유령 방지).
 *
 * <p>줄에 서 있지 않은 회원의 갱신은 아무것도 하지 않는다(없는 항목을 되살리지 않는다). 처리 중 오류가 연결 처리를 막지 않도록 모두 삼키고 경고만 남긴다.
 */
@Slf4j
@Component
class MatchConnectionTracker {

    /** 회원 번호 → 이 서버에 있는 그 회원의 연결들. */
    private final Map<Long, Set<String>> sessionsByUser = new ConcurrentHashMap<>();

    /** 연결 번호 → 회원 번호. */
    private final Map<String, Long> userBySession = new ConcurrentHashMap<>();

    private final MatchService matches;

    MatchConnectionTracker(MatchService matches) {
        this.matches = matches;
    }

    @EventListener
    void onConnected(SessionConnectedEvent event) {
        String sessionId = StompHeaderAccessor.wrap(event.getMessage()).getSessionId();
        Long userId = userId(event.getUser());
        if (sessionId == null || userId == null) {
            return;
        }
        userBySession.put(sessionId, userId);
        sessionsByUser.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet()).add(sessionId);
    }

    @EventListener
    void onDisconnect(SessionDisconnectEvent event) {
        String sessionId = event.getSessionId();
        Long userId = sessionId == null ? null : userBySession.remove(sessionId);
        if (userId == null) {
            return;
        }
        boolean last = removeSession(userId, sessionId);
        if (last) {
            try {
                matches.disconnected(userId);
            } catch (RuntimeException e) {
                log.warn("연결이 끊긴 회원을 줄에서 빼지 못했다. user={} 원인={}", userId, e.getClass().getName());
            }
        }
    }

    /**
     * @return 이 회원의 마지막 연결이었는지
     */
    private boolean removeSession(long userId, String sessionId) {
        boolean[] last = {false};
        sessionsByUser.computeIfPresent(
                userId,
                (id, sessions) -> {
                    sessions.remove(sessionId);
                    if (sessions.isEmpty()) {
                        last[0] = true;
                        return null;
                    }
                    return sessions;
                });
        return last[0];
    }

    @Scheduled(fixedDelayString = "${ubnori.match.refresh:10s}")
    void refreshAll() {
        for (Long userId : sessionsByUser.keySet()) {
            try {
                matches.keepAlive(userId);
            } catch (RuntimeException e) {
                log.warn("줄 항목을 갱신하지 못했다. user={} 원인={}", userId, e.getClass().getName());
            }
        }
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
