package com.ubnori.global.config;

import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * {@code @Scheduled} 작업(증명서 파기 등)을 켠다.
 *
 * <p>{@code @Scheduled} 작업이 돌 스케줄러를 여기서 직접 둔다. 웹소켓 중계기가 자기 {@code TaskScheduler} 빈({@code
 * messageBrokerTaskScheduler})을 만들면 부트가 기본 스케줄러를 만들지 않고(다른 {@code TaskScheduler} 빈이 있으면 물러난다), 스프링은
 * 유일한 {@code TaskScheduler} 빈으로 {@code @Scheduled} 작업을 돌려 버려 모든 예약 작업이 중계기 스레드({@code
 * MessageBroker-})로 옮겨 간다. {@code taskScheduler}라는 이름의 빈이 있으면 {@code TaskScheduler} 빈이 여럿이어도
 * {@code @Scheduled}가 이것을 쓴다. 부트의 빌더로 만들어 {@code spring.task.scheduling.*} 설정도 그대로 따른다.
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {

    @Bean(name = "taskScheduler")
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.build();
    }
}
