package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GameEmotePropertiesTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(Config.class);

    @EnableConfigurationProperties(GameEmoteProperties.class)
    static class Config {}

    @Test
    void 설정이_없으면_쿨다운은_2초다() {
        runner.run(
                context ->
                        assertThat(context.getBean(GameEmoteProperties.class).cooldown())
                                .isEqualTo(Duration.ofSeconds(2)));
    }

    @Test
    void 설정으로_바꿀_수_있다() {
        runner.withPropertyValues("ubnori.game.emote.cooldown=500ms")
                .run(
                        context ->
                                assertThat(context.getBean(GameEmoteProperties.class).cooldown())
                                        .isEqualTo(Duration.ofMillis(500)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0s", "-1s", "0ms"})
    void 잘못된_쿨다운이면_서버가_뜨지_않는다(String value) {
        runner.withPropertyValues("ubnori.game.emote.cooldown=" + value)
                .run(context -> assertThat(context).hasFailed());
    }
}
