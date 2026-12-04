package com.ubnori.game.state;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** {@link GameSeeder} 빈. 이미 있는 게임 번호면 실패한다(저장소의 {@code create}와 같다). */
@TestConfiguration(proxyBeanMethods = false)
public class GameSeederConfig {

    @Bean
    GameSeeder gameSeeder(GameStateStore store) {
        return session -> {
            if (!store.create(session)) {
                throw new IllegalStateException("이미 있는 게임 번호다: " + session.gameId());
            }
        };
    }
}
