package com.ubnori.realtime;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.ubnori.match.MatchService;
import java.security.Principal;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/** 연결 추적이 줄 항목의 갱신과 정리를 올바르게 부르는지 확인한다. */
class MatchConnectionTrackerTest {

    private final MatchService matches = mock(MatchService.class);
    private final MatchConnectionTracker tracker = new MatchConnectionTracker(matches);

    private static SessionConnectedEvent connected(String sessionId, long userId) {
        Principal user = () -> String.valueOf(userId);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECTED);
        accessor.setSessionId(sessionId);
        accessor.setUser(user);
        Message<byte[]> message =
                MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        return new SessionConnectedEvent("test", message, user);
    }

    private static SessionDisconnectEvent disconnect(String sessionId, long userId) {
        Principal user = () -> String.valueOf(userId);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        accessor.setSessionId(sessionId);
        accessor.setUser(user);
        Message<byte[]> message =
                MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        return new SessionDisconnectEvent("test", message, sessionId, CloseStatus.NORMAL, user);
    }

    @Test
    void 같은_회원의_연결이_둘일_때_하나만_끊기면_줄에서_빼지_않는다() {
        tracker.onConnected(connected("s1", 7));
        tracker.onConnected(connected("s2", 7));

        tracker.onDisconnect(disconnect("s1", 7));

        verify(matches, never()).disconnected(7);
    }

    @Test
    void 마지막_연결이_끊기면_한_번_뺀다() {
        tracker.onConnected(connected("s1", 7));
        tracker.onConnected(connected("s2", 7));

        tracker.onDisconnect(disconnect("s1", 7));
        tracker.onDisconnect(disconnect("s2", 7));
        tracker.onDisconnect(disconnect("s2", 7)); // 중복 이벤트

        verify(matches, times(1)).disconnected(7);
    }

    @Test
    void 연결한_적_없는_연결의_끊김은_아무_일도_없다() {
        tracker.onDisconnect(disconnect("ghost", 7));

        verifyNoInteractions(matches);
    }

    @Test
    void 갱신_주기에_연결된_회원마다_유효_시간을_늘린다() {
        tracker.onConnected(connected("s1", 7));
        tracker.onConnected(connected("s2", 8));

        tracker.refreshAll();

        verify(matches).keepAlive(7);
        verify(matches).keepAlive(8);
    }

    @Test
    void 끊긴_회원은_더_이상_갱신하지_않는다() {
        tracker.onConnected(connected("s1", 7));
        tracker.onDisconnect(disconnect("s1", 7));

        tracker.refreshAll();

        verify(matches, never()).keepAlive(anyLong());
    }

    @Test
    void 한_회원의_갱신이_실패해도_나머지는_계속한다() {
        tracker.onConnected(connected("s1", 7));
        tracker.onConnected(connected("s2", 8));
        doThrow(new IllegalStateException("redis")).when(matches).keepAlive(7);

        tracker.refreshAll();

        verify(matches).keepAlive(8);
    }

    @Test
    void 줄에서_빼다_실패해도_예외가_밖으로_나오지_않는다() {
        tracker.onConnected(connected("s1", 7));
        doThrow(new IllegalStateException("redis")).when(matches).disconnected(7);

        tracker.onDisconnect(disconnect("s1", 7));

        verify(matches).disconnected(7);
    }
}
