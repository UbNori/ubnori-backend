package com.ubnori.game;

import com.ubnori.game.engine.RandomThrower;
import com.ubnori.game.engine.Thrower;
import com.ubnori.game.state.GamePresenceProperties;
import com.ubnori.game.state.GameRecordProperties;
import com.ubnori.game.state.GameStateProperties;
import com.ubnori.game.state.GameTimerProperties;
import com.ubnori.game.state.GameTurnProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 순수 Java인 규칙 엔진을 Spring에 연결한다. 엔진 쪽은 프레임워크를 모른다. */
@Configuration
@EnableConfigurationProperties({
    GameProperties.class,
    GameStateProperties.class,
    GameTurnProperties.class,
    GamePresenceProperties.class,
    GameTimerProperties.class,
    GameRecordProperties.class
})
public class GameConfig {

    /** 서버 난수(SecureRandom)로 윷을 던진다. 결과는 항상 서버가 정하고 클라이언트 값은 믿지 않는다. */
    @Bean
    Thrower thrower(GameProperties properties) {
        return RandomThrower.secure(properties.flatProbability());
    }
}
