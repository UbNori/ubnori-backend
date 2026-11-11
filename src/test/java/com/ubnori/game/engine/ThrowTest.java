package com.ubnori.game.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 윷 던지기: 결과 판정, 이동 칸 수, 확률(설정값), 난수 던지기. */
class ThrowTest {

    @Test
    void 결과마다_이동_칸_수와_한_번_더_던지는지가_정해져_있다() {
        assertThat(YutResult.DO.steps()).isEqualTo(1);
        assertThat(YutResult.GAE.steps()).isEqualTo(2);
        assertThat(YutResult.GEOL.steps()).isEqualTo(3);
        assertThat(YutResult.YUT.steps()).isEqualTo(4);
        assertThat(YutResult.MO.steps()).isEqualTo(5);
        assertThat(YutResult.BACK_DO.steps()).isEqualTo(-1);

        assertThat(YutResult.values())
                .filteredOn(YutResult::grantsExtraThrow)
                .containsExactlyInAnyOrder(YutResult.YUT, YutResult.MO);
        assertThat(YutResult.values())
                .filteredOn(YutResult::isBack)
                .containsExactly(YutResult.BACK_DO);
    }

    @Test
    void 앞으로_가는_결과의_칸_수는_말판이_받는_1에서_5와_같다() {
        for (YutResult result : YutResult.values()) {
            if (!result.isBack()) {
                assertThat(result.steps()).isBetween(1, Board.MAX_STEPS);
            }
        }
    }

    @Test
    void 가락_4개의_면으로_결과를_정한다_16가지_모두() {
        // 0번 가락이 빽도 가락. true = 평평한 면
        for (int mask = 0; mask < 16; mask += 1) {
            boolean[] flat = {(mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0, (mask & 8) != 0};
            int flatCount = Integer.bitCount(mask);

            YutResult expected =
                    switch (flatCount) {
                        case 0 -> YutResult.MO;
                        case 1 -> flat[0] ? YutResult.BACK_DO : YutResult.DO;
                        case 2 -> YutResult.GAE;
                        case 3 -> YutResult.GEOL;
                        default -> YutResult.YUT;
                    };
            assertThat(RandomThrower.judge(flat))
                    .as("평평한 가락 %s", java.util.Arrays.toString(flat))
                    .isEqualTo(expected);
        }
    }

    @Test
    void 가락이_4개가_아니면_거절한다() {
        assertThatIllegalArgumentException().isThrownBy(() -> RandomThrower.judge(new boolean[3]));
    }

    @Test
    void 표준_확률은_도_3_16_개_6_16_걸_4_16_윷_1_16_모_1_16_빽도_1_16이다() {
        ThrowOdds odds = ThrowOdds.of(ThrowOdds.STANDARD_FLAT_PROBABILITY);

        assertThat(odds.of(YutResult.DO)).isCloseTo(3 / 16.0, within(1e-12));
        assertThat(odds.of(YutResult.GAE)).isCloseTo(6 / 16.0, within(1e-12));
        assertThat(odds.of(YutResult.GEOL)).isCloseTo(4 / 16.0, within(1e-12));
        assertThat(odds.of(YutResult.YUT)).isCloseTo(1 / 16.0, within(1e-12));
        assertThat(odds.of(YutResult.MO)).isCloseTo(1 / 16.0, within(1e-12));
        assertThat(odds.of(YutResult.BACK_DO)).isCloseTo(1 / 16.0, within(1e-12));
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.05, 0.3, 0.5, 0.6, 0.95})
    void 어떤_설정값이든_확률의_합은_1이다(double p) {
        ThrowOdds odds = ThrowOdds.of(p);

        double sum = 0;
        for (YutResult result : YutResult.values()) {
            sum += odds.of(result);
            assertThat(odds.of(result)).isBetween(0.0, 1.0);
        }
        assertThat(sum).isCloseTo(1.0, within(1e-12));
    }

    @Test
    void 평평한_면이_잘_나오게_설정하면_윷과_걸이_늘고_모가_줄어든다() {
        ThrowOdds standard = ThrowOdds.of(0.5);
        ThrowOdds flatter = ThrowOdds.of(0.7);

        assertThat(flatter.of(YutResult.YUT)).isGreaterThan(standard.of(YutResult.YUT));
        assertThat(flatter.of(YutResult.GEOL)).isGreaterThan(standard.of(YutResult.GEOL));
        assertThat(flatter.of(YutResult.MO)).isLessThan(standard.of(YutResult.MO));
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, 1.0, -0.1, 1.5, Double.NaN})
    void 확률은_0보다_크고_1보다_작아야_한다(double p) {
        assertThatIllegalArgumentException().isThrownBy(() -> ThrowOdds.of(p));
        assertThatIllegalArgumentException().isThrownBy(() -> new RandomThrower(new Random(), p));
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.5, 0.6})
    void 많이_던지면_결과의_비율이_설정한_확률에_가깝다(double p) {
        RandomThrower thrower = new RandomThrower(new Random(20261111L), p);
        int samples = 400_000;
        Map<YutResult, Integer> counts = new EnumMap<>(YutResult.class);
        for (int i = 0; i < samples; i += 1) {
            counts.merge(thrower.throwSticks(), 1, Integer::sum);
        }

        ThrowOdds odds = ThrowOdds.of(p);
        for (YutResult result : YutResult.values()) {
            assertThat(counts.getOrDefault(result, 0) / (double) samples)
                    .as("%s (p=%s)", result, p)
                    .isCloseTo(odds.of(result), within(0.005));
        }
    }

    @Test
    void 서버_난수로_던져도_모든_결과가_나오고_비율이_기대와_비슷하다() {
        RandomThrower thrower = RandomThrower.secure(0.5);
        Map<YutResult, Integer> counts = new EnumMap<>(YutResult.class);
        int samples = 160_000;
        for (int i = 0; i < samples; i += 1) {
            counts.merge(thrower.throwSticks(), 1, Integer::sum);
        }

        assertThat(counts.keySet()).containsExactlyInAnyOrder(YutResult.values());
        // 보안 난수라 값이 매번 다르므로 넉넉한 허용 오차(표준편차의 8배 안팎)로만 본다
        ThrowOdds odds = ThrowOdds.of(0.5);
        for (YutResult result : YutResult.values()) {
            assertThat(counts.get(result) / (double) samples)
                    .as(result.name())
                    .isCloseTo(odds.of(result), within(0.01));
        }
    }

    @Test
    void 같은_시드의_난수는_같은_순서로_던진다() {
        RandomThrower a = new RandomThrower(new Random(42), 0.5);
        RandomThrower b = new RandomThrower(new Random(42), 0.5);

        for (int i = 0; i < 50; i += 1) {
            assertThat(a.throwSticks()).isEqualTo(b.throwSticks());
        }
    }
}
