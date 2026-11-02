package com.ubnori;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 테스트용 MySQL, Redis 컨테이너. 운영과 같은 버전에서 마이그레이션과 연동을 검증한다. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    private static final int REDIS_PORT = 6379;

    @Bean
    @ServiceConnection
    MySQLContainer mysqlContainer() {
        return new MySQLContainer(DockerImageName.parse("mysql:8.4"));
    }

    /** 테스트는 개발용 임시 데이터(db/seed-sample) 없이 일반 마이그레이션만 적용한다. 개발 프로파일 설정보다 우선한다. */
    @Bean
    DynamicPropertyRegistrar flywayLocations() {
        return registry -> registry.add("spring.flyway.locations", () -> "classpath:db/migration");
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                .withExposedPorts(REDIS_PORT);
    }
}
