package com.ubnori.realtime;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.ubnori.global.config.CorsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;

/** 방송이 낸 순서대로 나가는 설정을 고정한다. */
class WebSocketConfigOrderTest {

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
