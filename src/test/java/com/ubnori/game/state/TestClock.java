package com.ubnori.game.state;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 테스트가 직접 움직이는 시계. 지금 시각에서 시작해 <b>앞으로만</b> 간다. 같은 시계를 JWT 발급 등 다른 곳도 쓰는데, JWT 검증은 실제 시각을 쓰므로 과거로
 * 돌리면 방금 발급한 토큰이 거절된다.
 */
public final class TestClock extends Clock {

    private volatile Instant now = Instant.now();

    public void advance(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("시계는 앞으로만 움직인다: " + duration);
        }
        now = now.plus(duration);
    }

    @Override
    public Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}
