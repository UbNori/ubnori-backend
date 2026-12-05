package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ubnori.game.engine.Game;
import com.ubnori.game.state.GamePresence;
import com.ubnori.game.state.GamePresenceProperties;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

/** 접속 기록을 한 번 못 써도 서버가 다시 시도해 접속 중인 사람이 이탈로 처리되지 않게 한다. */
class PresenceTrackerTest {

    private static final String GAME = "6f1c0d4e-1a2b-4c3d-8e9f-0a1b2c3d4e5f";
    private static final long USER = 7L;

    private final GamePresence presence = mock(GamePresence.class);
    private final GameSessionService games = mock(GameSessionService.class);
    private final SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
    private final PresenceTracker tracker =
            new PresenceTracker(
                    presence,
                    new GamePresenceProperties(
                            Duration.ofSeconds(60), Duration.ofSeconds(60), Duration.ofSeconds(20)),
                    games,
                    template,
                    Clock.systemUTC());

    private static SessionSubscribeEvent subscribe(String sessionId) {
        Principal user = () -> String.valueOf(USER);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId("t1");
        accessor.setDestination("/topic/games/" + GAME);
        accessor.setUser(user);
        Message<byte[]> message =
                MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        return new SessionSubscribeEvent("test", message, user);
    }

    @Test
    void 접속_기록을_못_썼으면_갱신_주기에_다시_시도해_접속으로_바로잡는다() {
        when(presence.join(GAME, USER, "s1"))
                .thenThrow(new IllegalStateException("redis 일시 오류"))
                .thenReturn(GamePresence.Change.JOINED);
        when(games.get(GAME, USER))
                .thenReturn(new GameSession(GAME, List.of(USER, 8L), 0, Game.start(0)));

        tracker.onSubscribe(subscribe("s1"));
        verify(presence, times(1)).join(GAME, USER, "s1");

        tracker.refreshAll();

        verify(presence, times(2)).join(GAME, USER, "s1");
        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(template).convertAndSend(eq("/topic/games/" + GAME), sent.capture());
        assertThat(sent.getValue()).isInstanceOf(GameMessages.PresenceMessage.class);

        // 한 번 성공하면 더는 다시 쓰지 않고 기록의 유효 시간만 늘린다.
        tracker.refreshAll();
        verify(presence, times(2)).join(GAME, USER, "s1");
        verify(presence).refresh(GAME, USER, "s1");
    }

    @Test
    void 처음부터_잘_썼으면_갱신_때_다시_쓰지_않는다() {
        when(presence.join(GAME, USER, "s1")).thenReturn(GamePresence.Change.NONE);

        tracker.onSubscribe(subscribe("s1"));
        tracker.refreshAll();

        verify(presence, times(1)).join(GAME, USER, "s1");
        verify(presence).refresh(GAME, USER, "s1");
        verify(template, never()).convertAndSend(any(String.class), any(Object.class));
    }
}
