package com.ubnori.global.time;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

/**
 * 저장하는 시각은 서버 JVM의 시간대와 상관없이 서울 기준이어야 한다. CI처럼 JVM이 UTC로 도는 곳에서 {@code LocalDateTime.now()}를 쓰면 9시간
 * 어긋난 값이 저장되고, 읽을 때 서울 시각으로 해석해 API의 시각이 틀린다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class AuditingTimeTest {

    @Autowired EntityManager em;

    @Test
    void 생성_시각은_JVM_시간대와_상관없이_서울_기준으로_저장된다() {
        LocalDateTime before = Times.now().minusSeconds(5);
        University university =
                University.builder()
                        .name("시각테스트대학교")
                        .shortName("시각테")
                        .primaryColor("#14213D")
                        .active(true)
                        .build();

        em.persist(university);
        em.flush();

        assertThat(university.getCreatedAt()).isBetween(before, Times.now().plusSeconds(5));
    }
}
