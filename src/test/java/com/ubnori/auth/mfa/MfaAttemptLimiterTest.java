package com.ubnori.auth.mfa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.exception.BusinessException;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 틀린 횟수 제한을 실제 Redis로 확인한다. 회원 번호는 다른 테스트와 겹치지 않게 큰 무작위 값을 쓴다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class MfaAttemptLimiterTest {

    @Autowired MfaAttemptLimiter limiter;
    @Autowired MfaProperties properties;
    @Autowired StringRedisTemplate redis;

    private final long userId =
            1_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);

    @Test
    void 최대_횟수_미만으로_틀리면_잠기지_않는다() {
        for (int i = 0; i < properties.maxFailures() - 1; i++) {
            limiter.recordFailure(userId);
        }

        assertThatCode(() -> limiter.checkNotLocked(userId)).doesNotThrowAnyException();
        limiter.clear(userId);
    }

    @Test
    void 최대_횟수만큼_틀리면_잠기고_이유_코드가_MFA_LOCKED다() {
        for (int i = 0; i < properties.maxFailures(); i++) {
            limiter.recordFailure(userId);
        }

        assertThatThrownBy(() -> limiter.checkNotLocked(userId))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(MfaErrorCode.MFA_LOCKED));
        limiter.clear(userId);
    }

    @Test
    void 성공해서_횟수를_지우면_다시_쓸_수_있다() {
        for (int i = 0; i < properties.maxFailures(); i++) {
            limiter.recordFailure(userId);
        }

        limiter.clear(userId);

        assertThatCode(() -> limiter.checkNotLocked(userId)).doesNotThrowAnyException();
    }

    @Test
    void 횟수는_회원마다_따로_센다() {
        for (int i = 0; i < properties.maxFailures(); i++) {
            limiter.recordFailure(userId);
        }

        assertThatCode(() -> limiter.checkNotLocked(userId + 1)).doesNotThrowAnyException();
        limiter.clear(userId);
    }

    @Test
    void 잠금은_저절로_풀리도록_만료_시간이_걸린다() {
        limiter.recordFailure(userId);

        Long ttl = redis.getExpire("mfa-fail:" + userId);

        assertThat(ttl).isPositive().isLessThanOrEqualTo(properties.lockDuration().toSeconds());
        limiter.clear(userId);
    }
}
