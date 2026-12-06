package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.util.Optional;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class RoomCodesTest {

    /** {@code nextInt}가 항상 같은 값을 돌려주는 난수. */
    private static RandomGenerator always(int value) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public int nextInt(int bound) {
                return value;
            }
        };
    }

    @Test
    void 글자_집합은_31자이고_헷갈리는_글자가_없다() {
        assertThat(RoomCodes.ALPHABET).hasSize(31).doesNotContain("0", "O", "1", "I", "L");
        assertThat(RoomCodes.ALPHABET.chars().distinct().count()).isEqualTo(31);
    }

    @Test
    void 난수가_정한_자리의_글자로_만든다() {
        assertThat(RoomCodes.generate(always(0), 6)).isEqualTo("AAAAAA");
        assertThat(RoomCodes.generate(always(30), 6)).isEqualTo("999999");
        assertThat(RoomCodes.generate(always(0), 4)).isEqualTo("AAAA");
    }

    @Test
    void 안전한_난수로_만든_코드는_모두_길이와_글자_집합이_맞다() {
        SecureRandom random = new SecureRandom();
        for (int i = 0; i < 2000; i++) {
            String code = RoomCodes.generate(random, 6);

            assertThat(code).hasSize(6);
            assertThat(code).matches("[" + RoomCodes.ALPHABET + "]{6}");
            assertThat(RoomCodes.normalize(code, 6)).contains(code);
        }
    }

    @Test
    void 앞뒤_공백을_자르고_대문자로_바꾼다() {
        assertThat(RoomCodes.normalize("  k7m2xq ", 6)).isEqualTo(Optional.of("K7M2XQ"));
        assertThat(RoomCodes.normalize("K7M2XQ", 6)).isEqualTo(Optional.of("K7M2XQ"));
        assertThat(RoomCodes.normalize("\tk7m2xq\n", 6)).isEqualTo(Optional.of("K7M2XQ"));
    }

    @Test
    void 이상한_입력은_예외_없이_없는_코드로_본다() {
        String longInput = "A".repeat(10_000);
        for (String raw :
                new String[] {
                    null,
                    "",
                    "   ",
                    "K7M2X", // 짧음
                    "K7M2XQ1", // 김
                    "K7M2XO", // 뺀 글자(O)
                    "K7M2X0", // 뺀 글자(0)
                    "K7M2XL", // 뺀 글자(L)
                    "ｋ7m2xq", // 전각
                    "한글한글한글",
                    "K7M2/Q", // 구분자
                    "K7M 2XQ", // 가운데 공백
                    "K7M2XQ%00",
                    longInput
                }) {
            assertThat(RoomCodes.normalize(raw, 6))
                    .as("입력 %s", raw == null ? "null" : raw.length() > 20 ? "긴 문자열" : raw)
                    .isEmpty();
        }
    }

    @Test
    void 길이는_설정을_따른다() {
        assertThat(RoomCodes.normalize("K7M2XQ", 8)).isEmpty();
        assertThat(RoomCodes.normalize("K7M2XQAB", 8)).contains("K7M2XQAB");
    }
}
