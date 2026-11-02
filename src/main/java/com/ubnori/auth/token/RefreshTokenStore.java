package com.ubnori.auth.token;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Refresh 토큰 저장소. 토큰은 추측할 수 없는 무작위 값이고, Redis에는 원문이 아니라 해시만 저장한다(Redis가 유출돼도 토큰을 쓸 수 없다). 토큰은 한 번만
 * 쓸 수 있어서, 재발급할 때마다 꺼내면서 삭제하고 새 토큰을 발급한다.
 */
@Component
public class RefreshTokenStore {

    private static final String KEY_PREFIX = "refresh:";
    private static final int TOKEN_BYTES = 32;

    private final StringRedisTemplate redis;
    private final JwtProperties properties;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenStore(StringRedisTemplate redis, JwtProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** 새 토큰을 만들어 저장하고 원문을 돌려준다. 원문은 이때만 알 수 있다. */
    public String issue(long userId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(key(token), String.valueOf(userId), properties.refreshTokenTtl());
        return token;
    }

    /**
     * 토큰을 한 번만 쓰도록 조회와 삭제를 한꺼번에(GETDEL, 원자적으로) 한다. 같은 토큰으로 동시에 두 번 요청해도 한쪽만 성공한다. 없거나 이미 쓴 토큰이면 비어
     * 있다.
     */
    public Optional<Long> consume(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String userId = redis.opsForValue().getAndDelete(key(token));
        if (userId == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(userId));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** 로그아웃 때 토큰을 폐기한다. 없는 토큰이어도 조용히 넘어간다. */
    public void revoke(String token) {
        if (token != null && !token.isBlank()) {
            redis.delete(key(token));
        }
    }

    private static String key(String token) {
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
