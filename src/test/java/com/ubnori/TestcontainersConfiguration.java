package com.ubnori;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 테스트용 MySQL, Redis, S3Mock 컨테이너. 운영과 같은 버전에서 마이그레이션과 연동을 검증한다. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    private static final int REDIS_PORT = 6379;
    private static final int S3_PORT = 9090;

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

    /** 로컬 개발과 같은 S3 대체품(Adobe S3Mock). 버킷은 로컬 프로파일이 쓰는 이름으로 미리 만든다. */
    @Bean
    GenericContainer<?> s3MockContainer() {
        return new GenericContainer<>(DockerImageName.parse("adobe/s3mock:5"))
                .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", "ubnori-local")
                .withExposedPorts(S3_PORT)
                .waitingFor(Wait.forHttp("/").forStatusCode(200));
    }

    /** 컨테이너가 뜬 뒤의 실제 주소를 저장소 설정(ubnori.storage.endpoint)에 넣는다. */
    @Bean
    DynamicPropertyRegistrar storageEndpoint(
            @Qualifier("s3MockContainer") GenericContainer<?> s3MockContainer) {
        return registry ->
                registry.add(
                        "ubnori.storage.endpoint",
                        () ->
                                "http://%s:%d"
                                        .formatted(
                                                s3MockContainer.getHost(),
                                                s3MockContainer.getMappedPort(S3_PORT)));
    }
}
