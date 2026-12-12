package com.ubnori.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class TemporaryNicknameTest {

    private static RandomGenerator sequence(Integer... values) {
        Deque<Integer> queue = new ArrayDeque<>(List.of(values));
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public int nextInt(int bound) {
                return queue.remove();
            }
        };
    }

    @Test
    void 이용자와_숫자_6자리다() {
        String name = TemporaryNickname.next(new java.util.Random(1), taken -> false);

        assertThat(name).matches("^이용자\\d{6}$");
    }

    @Test
    void 이미_있는_이름이면_다시_뽑는다() {
        String name = TemporaryNickname.next(sequence(7, 7, 8), "이용자000007"::equals);

        assertThat(name).isEqualTo("이용자000008");
    }

    @Test
    void 끝내_비는_이름이_없으면_실패한다() {
        assertThatThrownBy(() -> TemporaryNickname.next(new java.util.Random(1), taken -> true))
                .isInstanceOf(IllegalStateException.class);
    }
}
