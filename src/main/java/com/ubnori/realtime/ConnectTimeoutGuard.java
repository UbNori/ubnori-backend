package com.ubnori.realtime;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

/**
 * 연결을 연 뒤 제한 시간 안에 STOMP CONNECT 인증을 통과하지 못한 연결을 끊는다. 스프링의 기본 점검(timeToFirstMessage)은 타이머가 아니라 새
 * 연결이 들어올 때만 돌아서, 혼자 열려 있는 연결을 끊지 못한다. 그래서 연결마다 제한 시간 뒤의 점검을 직접 예약한다.
 */
@Component
class ConnectTimeoutGuard implements WebSocketHandlerDecoratorFactory {

    private final Duration timeout;
    private final Set<String> authenticated = ConcurrentHashMap.newKeySet();
    private final Map<String, ScheduledFuture<?>> checks = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(
                    runnable -> {
                        Thread thread = new Thread(runnable, "ws-connect-timeout");
                        thread.setDaemon(true);
                        return thread;
                    });

    ConnectTimeoutGuard(WebSocketProperties properties) {
        this.timeout = properties.connectTimeout();
    }

    /** 이 연결이 인증을 통과했다. 더는 제한 시간에 걸리지 않는다. */
    void markAuthenticated(String sessionId) {
        authenticated.add(sessionId);
    }

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                checks.put(
                        session.getId(),
                        scheduler.schedule(
                                () -> closeIfNotAuthenticated(session),
                                timeout.toMillis(),
                                TimeUnit.MILLISECONDS));
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus)
                    throws Exception {
                ScheduledFuture<?> check = checks.remove(session.getId());
                if (check != null) {
                    check.cancel(false);
                }
                authenticated.remove(session.getId());
                super.afterConnectionClosed(session, closeStatus);
            }
        };
    }

    private void closeIfNotAuthenticated(WebSocketSession session) {
        checks.remove(session.getId());
        if (authenticated.contains(session.getId()) || !session.isOpen()) {
            return;
        }
        try {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("연결 시간 초과"));
        } catch (Exception e) {
            // 이미 닫히는 중이면 할 일이 없다.
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
    }
}
