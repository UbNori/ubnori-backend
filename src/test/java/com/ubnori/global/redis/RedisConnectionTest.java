package com.ubnori.global.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RedisConnectionTest {

    @Autowired StringRedisTemplate redis;

    @Test
    void Redis에_값을_저장하고_만료시간을_지정해_읽는다() {
        redis.opsForValue().set("test:ping", "pong", Duration.ofSeconds(30));

        assertThat(redis.opsForValue().get("test:ping")).isEqualTo("pong");
        assertThat(redis.getExpire("test:ping")).isPositive().isLessThanOrEqualTo(30);
    }
}
