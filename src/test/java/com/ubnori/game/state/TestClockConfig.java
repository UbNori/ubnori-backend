package com.ubnori.game.state;

import java.time.Clock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 앱의 {@link Clock}을 {@link TestClock}으로 바꾼다. 테스트에서 {@code @Autowired TestClock}으로 받아 움직인다. */
@TestConfiguration(proxyBeanMethods = false)
public class TestClockConfig {

    @Bean
    TestClock testClock() {
        return new TestClock();
    }

    @Bean
    @Primary
    Clock primaryTestClock(TestClock testClock) {
        return testClock;
    }
}
