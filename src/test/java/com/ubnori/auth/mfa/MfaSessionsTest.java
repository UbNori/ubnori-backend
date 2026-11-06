package com.ubnori.auth.mfa;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class MfaSessionsTest {

    private static final Instant VERIFIED_AT = Instant.parse("2026-11-06T00:00:00Z");

    private static MfaSessions at(String now) {
        return new MfaSessions(
                Clock.fixed(Instant.parse(now), ZoneOffset.UTC),
                new MfaProperties(
                        "윱놀이",
                        java.util.Base64.getEncoder().encodeToString(new byte[32]),
                        Duration.ofHours(12),
                        5,
                        Duration.ofMinutes(15)));
    }

    @Test
    void 코드를_입력한_직후와_유효_시간_안에서는_유효하다() {
        assertThat(at("2026-11-06T00:00:00Z").isActive(VERIFIED_AT)).isTrue();
        assertThat(at("2026-11-06T11:59:59Z").isActive(VERIFIED_AT)).isTrue();
    }

    @Test
    void 정확히_유효_시간이_지나면_유효하지_않다() {
        assertThat(at("2026-11-06T12:00:00Z").isActive(VERIFIED_AT)).isFalse();
        assertThat(at("2026-11-07T00:00:00Z").isActive(VERIFIED_AT)).isFalse();
    }

    @Test
    void 코드를_입력한_적이_없으면_유효하지_않다() {
        assertThat(at("2026-11-06T00:00:00Z").isActive(null)).isFalse();
    }

    @Test
    void 현재_시각은_시계에서_가져온다() {
        assertThat(at("2026-11-06T09:30:00Z").now())
                .isEqualTo(Instant.parse("2026-11-06T09:30:00Z"));
    }
}
