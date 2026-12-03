package com.ubnori.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * {@code @Scheduled} 작업(증명서 파기 등)이 부트의 기본 스케줄러 스레드({@code scheduling-})에서 도는지 확인한다. 웹소켓 중계기가 자기
 * {@code TaskScheduler} 빈을 만들면 부트의 기본 스케줄러가 물러나고, 모든 {@code @Scheduled} 작업이 중계기 스레드로 옮겨 가기 때문이다.
 */
@Import({TestcontainersConfiguration.class, ScheduledThreadTest.Probe.class})
@SpringBootTest
class ScheduledThreadTest {

    private static final BlockingQueue<String> THREADS = new LinkedBlockingQueue<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class Probe {
        @Scheduled(fixedDelay = 50)
        void tick() {
            THREADS.offer(Thread.currentThread().getName());
        }
    }

    @Test
    void Scheduled_작업은_부트의_기본_스케줄러_스레드에서_돈다() throws Exception {
        String thread = THREADS.poll(10, TimeUnit.SECONDS);

        assertThat(thread).startsWith("scheduling-");
    }
}
