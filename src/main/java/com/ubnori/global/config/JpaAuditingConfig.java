package com.ubnori.global.config;

import com.ubnori.global.time.Times;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

@Configuration
@EnableJpaAuditing(dateTimeProviderRef = "seoulDateTimeProvider")
public class JpaAuditingConfig {

    /** 생성·수정 시각을 서버 JVM의 시간대가 아니라 서울 시각으로 채운다(읽을 때 서울 시각으로 해석하므로 저장도 같은 기준이어야 한다). */
    @Bean
    DateTimeProvider seoulDateTimeProvider() {
        return () -> Optional.of(Times.now());
    }
}
