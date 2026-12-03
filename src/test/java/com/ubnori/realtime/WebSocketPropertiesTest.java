package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/** 웹소켓 설정이 설정 파일에서 읽히고, 잘못된 값이면 서버가 뜨지 않는지 확인한다. */
class WebSocketPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(WebSocketProperties.class)
    static class PropertiesOnly {}

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class);

    @Test
    void 설정이_없으면_기본값을_쓴다() {
        runner.run(
                context -> {
                    assertThat(context).hasNotFailed();
                    WebSocketProperties properties = context.getBean(WebSocketProperties.class);
                    assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(10));
                    assertThat(properties.messageSizeLimit()).isEqualTo(DataSize.ofKilobytes(64));
                    assertThat(properties.heartbeat()).isEqualTo(Duration.ofSeconds(10));
                });
    }

    @Test
    void 설정한_값을_읽는다() {
        runner.withPropertyValues(
                        "ubnori.websocket.connect-timeout=3s",
                        "ubnori.websocket.message-size-limit=16KB",
                        "ubnori.websocket.heartbeat=5s")
                .run(
                        context -> {
                            WebSocketProperties properties =
                                    context.getBean(WebSocketProperties.class);
                            assertThat(properties.connectTimeout())
                                    .isEqualTo(Duration.ofSeconds(3));
                            assertThat(properties.messageSizeLimit())
                                    .isEqualTo(DataSize.ofKilobytes(16));
                            assertThat(properties.heartbeat()).isEqualTo(Duration.ofSeconds(5));
                        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ubnori.websocket.connect-timeout=0s",
                "ubnori.websocket.connect-timeout=-1s",
                "ubnori.websocket.connect-timeout=2h",
                "ubnori.websocket.message-size-limit=0B",
                "ubnori.websocket.message-size-limit=100MB",
                "ubnori.websocket.heartbeat=0s",
                "ubnori.websocket.heartbeat=2h"
            })
    void 잘못된_값이면_서버가_뜨지_않는다(String property) {
        runner.withPropertyValues(property).run(context -> assertThat(context).hasFailed());
    }
}
