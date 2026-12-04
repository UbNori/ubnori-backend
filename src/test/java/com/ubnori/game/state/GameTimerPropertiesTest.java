package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.game.GameConfig;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GameTimerPropertiesTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(GameConfig.class);

    @Test
    void 설정이_없으면_기본값을_쓴다() {
        runner.run(
                context -> {
                    assertThat(context.getBean(GameTurnProperties.class))
                            .isEqualTo(
                                    new GameTurnProperties(
                                            Duration.ofSeconds(20), Duration.ofSeconds(1), 3));
                    assertThat(context.getBean(GamePresenceProperties.class))
                            .isEqualTo(
                                    new GamePresenceProperties(
                                            Duration.ofSeconds(60),
                                            Duration.ofSeconds(60),
                                            Duration.ofSeconds(20)));
                    assertThat(context.getBean(GameTimerProperties.class))
                            .isEqualTo(new GameTimerProperties(Duration.ofMillis(500)));
                });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ubnori.game.turn.limit=0s",
                "ubnori.game.turn.slack=-1s",
                "ubnori.game.turn.max-timeouts=0",
                "ubnori.game.presence.grace=0s",
                "ubnori.game.presence.ttl=0s",
                "ubnori.game.presence.refresh=0s",
                "ubnori.game.timer.scan-interval=0s"
            })
    void 잘못된_설정이면_서버가_뜨지_않는다(String property) {
        runner.withPropertyValues(property).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void 허용_시간이_0이어도_괜찮다() {
        runner.withPropertyValues("ubnori.game.turn.slack=0s")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
