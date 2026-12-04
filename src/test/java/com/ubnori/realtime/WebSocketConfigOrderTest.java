package com.ubnori.realtime;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.ubnori.global.config.CorsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;

/** 같은 연결의 구독과 `sync`가 보낸 순서대로 처리돼야 "구독 → sync" 약속이 서버에서 지켜진다. */
class WebSocketConfigOrderTest {

    @Test
    void 한_연결의_프레임은_받은_순서대로_처리한다() {
        WebSocketConfig config =
                new WebSocketConfig(
                        mock(WebSocketProperties.class),
                        mock(CorsProperties.class),
                        mock(StompAuthInterceptor.class),
                        mock(StompErrorHandler.class),
                        mock(ConnectTimeoutGuard.class),
                        mock(TaskScheduler.class));
        StompEndpointRegistry registry = mock(StompEndpointRegistry.class, RETURNS_DEEP_STUBS);

        config.registerStompEndpoints(registry);

        verify(registry).setPreserveReceiveOrder(true);
    }

    @Test
    void 방송은_낸_순서대로_나간다() {
        WebSocketProperties properties = mock(WebSocketProperties.class, RETURNS_DEEP_STUBS);
        WebSocketConfig config =
                new WebSocketConfig(
                        properties,
                        mock(CorsProperties.class),
                        mock(StompAuthInterceptor.class),
                        mock(StompErrorHandler.class),
                        mock(ConnectTimeoutGuard.class),
                        mock(TaskScheduler.class));
        MessageBrokerRegistry registry = mock(MessageBrokerRegistry.class, RETURNS_DEEP_STUBS);

        config.configureMessageBroker(registry);

        verify(registry).setPreservePublishOrder(true);
    }
}
