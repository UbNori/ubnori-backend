package com.ubnori.game.record;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 저장기 전용 스레드. 공용 예약 스레드는 하나뿐이고 턴 타이머가 그 위에서 돌기 때문에, DB가 느리거나 죽었을 때 저장이 거기서 기다리면 모든 판의 타이머가 같이 멈춘다.
 */
@Configuration
class GameRecordConfig {

    @Bean
    ThreadPoolTaskScheduler gameRecordScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("game-record-");
        return scheduler;
    }
}
