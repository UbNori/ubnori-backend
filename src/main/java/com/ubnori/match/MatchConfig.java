package com.ubnori.match;

import java.util.random.RandomGenerator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 매칭·친선전 방 설정과 자리 순서·선공·초대 코드를 정하는 난수. */
@Configuration
@EnableConfigurationProperties({MatchProperties.class, RoomProperties.class})
public class MatchConfig {

    @Bean
    RandomGenerator matchRandom() {
        return new java.security.SecureRandom();
    }
}
