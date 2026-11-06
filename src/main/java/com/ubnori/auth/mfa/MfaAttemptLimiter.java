package com.ubnori.auth.mfa;

import com.ubnori.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 인증 코드를 틀린 횟수를 세어, 많이 틀리면 잠깐 잠근다. 6자리 코드는 100만 가지라 제한이 없으면 무차별 대입으로 맞출 수 있다. 첫 실패부터 {@code
 * lockDuration} 안에 {@code maxFailures}번 틀리면 그 시간이 지날 때까지 잠기고(맞는 코드를 넣어도 거절), 성공하면 횟수를 지운다. 서버가 여러
 * 대여도 Redis로 함께 센다.
 */
@Component
@RequiredArgsConstructor
public class MfaAttemptLimiter {

    private static final String KEY_PREFIX = "mfa-fail:";

    private final StringRedisTemplate redis;
    private final MfaProperties properties;

    /**
     * @throws BusinessException 잠겨 있을 때
     */
    public void checkNotLocked(long userId) {
        String count = redis.opsForValue().get(key(userId));
        if (count != null && Long.parseLong(count) >= properties.maxFailures()) {
            throw new BusinessException(MfaErrorCode.MFA_LOCKED);
        }
    }

    public void recordFailure(long userId) {
        Long count = redis.opsForValue().increment(key(userId));
        if (count != null && count == 1L) {
            redis.expire(key(userId), properties.lockDuration());
        }
    }

    public void clear(long userId) {
        redis.delete(key(userId));
    }

    private static String key(long userId) {
        return KEY_PREFIX + userId;
    }
}
