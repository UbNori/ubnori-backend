package com.ubnori.game.record;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** 저장기 전용 스레드. 저장은 DB가 느리거나 죽으면 오래 기다린다. 턴 타이머가 도는 공용 예약 스레드를 붙잡지 않게 따로 둔다. */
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
