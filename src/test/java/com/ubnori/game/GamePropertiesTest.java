package com.ubnori.game;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.game.engine.RandomThrower;
import com.ubnori.game.engine.Thrower;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 게임 설정(윷가락 확률)이 설정 파일에서 읽히고, 잘못된 값이면 서버가 뜨지 않는지 확인한다. */
class GamePropertiesTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(GameConfig.class);

    @Test
    void 설정이_없으면_표준_확률_0_5를_쓴다() {
        runner.run(
                context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(GameProperties.class).flatProbability())
                            .isEqualTo(0.5);
                });
    }

    @Test
    void 설정한_확률을_읽는다() {
        runner.withPropertyValues("ubnori.game.flat-probability=0.6")
                .run(
                        context ->
                                assertThat(context.getBean(GameProperties.class).flatProbability())
                                        .isEqualTo(0.6));
    }

    @Test
    void 던지기는_서버_난수_던지기_객체로_등록된다() {
        runner.run(
                context -> {
                    Thrower thrower = context.getBean(Thrower.class);
                    assertThat(thrower).isInstanceOf(RandomThrower.class);
                    assertThat(thrower.throwSticks()).isNotNull();
                });
    }

    @Test
    void 확률이_0_이하이거나_1_이상이면_서버가_뜨지_않는다() {
        for (String value : new String[] {"0", "1", "-0.2", "1.5"}) {
            runner.withPropertyValues("ubnori.game.flat-probability=" + value)
                    .run(context -> assertThat(context).as("확률 " + value).hasFailed());
        }
    }
}
