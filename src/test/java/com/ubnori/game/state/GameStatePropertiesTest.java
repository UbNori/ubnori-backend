package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.game.GameConfig;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GameStatePropertiesTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(GameConfig.class);

    @Test
    void 설정이_없으면_기본값을_쓴다() {
        runner.run(
                context ->
                        assertThat(context.getBean(GameStateProperties.class))
                                .isEqualTo(
                                        new GameStateProperties(
                                                Duration.ofHours(6),
                                                Duration.ofMinutes(10),
                                                Duration.ofSeconds(5),
                                                Duration.ofSeconds(1))));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ubnori.game.state.active-ttl=0s",
                "ubnori.game.state.finished-ttl=0s",
                "ubnori.game.state.lock-ttl=0s",
                "ubnori.game.state.lock-wait=-1s"
            })
    void 잘못된_시간_설정이면_서버가_뜨지_않는다(String property) {
        runner.withPropertyValues(property).run(context -> assertThat(context).hasFailed());
    }
}
