package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class MatchPropertiesTest {

    static MatchProperties defaults() {
        return new MatchProperties(
                100,
                50,
                Duration.ofSeconds(10),
                500,
                false,
                Duration.ofSeconds(30),
                Duration.ofSeconds(10),
                Duration.ofSeconds(1),
                500);
    }

    @Test
    void 허용_범위는_기다린_시간에_따라_단계적으로_넓어지고_상한에서_멈춘다() {
        MatchProperties p = defaults();

        assertThat(p.rangeFor(Duration.ZERO)).isEqualTo(100);
        assertThat(p.rangeFor(Duration.ofMillis(9_999))).isEqualTo(100);
        assertThat(p.rangeFor(Duration.ofSeconds(10))).isEqualTo(150);
        assertThat(p.rangeFor(Duration.ofSeconds(80))).isEqualTo(500);
        assertThat(p.rangeFor(Duration.ofSeconds(1000))).isEqualTo(500);
    }

    @Test
    void 기다린_시간이_음수면_0으로_본다() {
        assertThat(defaults().rangeFor(Duration.ofSeconds(-5))).isEqualTo(100);
    }

    @Test
    void 기본값이_스펙과_같다() {
        MatchProperties p =
                new MatchProperties(
                        100,
                        50,
                        Duration.ofSeconds(10),
                        500,
                        false,
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(1),
                        500);
        assertThat(p).isEqualTo(defaults());
    }

    @Test
    void 잘못된_값이면_만들_수_없다() {
        Duration s = Duration.ofSeconds(1);
        assertInvalid(-1, 50, s, 500, s.multipliedBy(30), s.multipliedBy(10), s, 500);
        assertInvalid(100, -1, s, 500, s.multipliedBy(30), s.multipliedBy(10), s, 500);
        assertInvalid(100, 50, Duration.ZERO, 500, s.multipliedBy(30), s.multipliedBy(10), s, 500);
        assertInvalid(100, 50, s, 99, s.multipliedBy(30), s.multipliedBy(10), s, 500);
        assertInvalid(100, 50, s, 500, Duration.ZERO, s, s, 500);
        assertInvalid(100, 50, s, 500, s.multipliedBy(30), Duration.ZERO, s, 500);
        assertInvalid(100, 50, s, 500, s.multipliedBy(30), s.multipliedBy(30), s, 500);
        assertInvalid(100, 50, s, 500, s.multipliedBy(30), s.multipliedBy(10), Duration.ZERO, 500);
        assertInvalid(100, 50, s, 500, s.multipliedBy(30), s.multipliedBy(10), s, 1);
    }

    private static void assertInvalid(
            int initial,
            int step,
            Duration interval,
            int max,
            Duration queueTtl,
            Duration refresh,
            Duration scan,
            int limit) {
        assertThatThrownBy(
                        () ->
                                new MatchProperties(
                                        initial, step, interval, max, false, queueTtl, refresh,
                                        scan, limit))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
