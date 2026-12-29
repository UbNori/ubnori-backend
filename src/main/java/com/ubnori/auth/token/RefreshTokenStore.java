package com.ubnori.auth.token;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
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

    /** 토큰이 가리키는 로그인 세션. mfaVerifiedAt은 이 세션에서 2단계 인증 코드를 입력한 시각이고, 입력한 적이 없으면 null이다. */
    public record RefreshSession(long userId, Instant mfaVerifiedAt) {}

    /** 새 토큰을 만들어 저장하고 원문을 돌려준다. 원문은 이때만 알 수 있다. */
    public String issue(long userId) {
        return issue(userId, null);
    }

    /**
     * 2단계 인증을 마친 시각까지 함께 저장한다. 재발급할 때마다 이 값을 이어받아(늘리지 않고), 로그인이 유지되는 동안에도 정해진 시간이 지나면 코드를 다시 입력하게
     * 한다.
     */
    public String issue(long userId, Instant mfaVerifiedAt) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String value =
                mfaVerifiedAt == null
                        ? String.valueOf(userId)
                        : userId + ":" + mfaVerifiedAt.getEpochSecond();
        redis.opsForValue().set(key(token), value, properties.refreshTokenTtl());
        return token;
    }

    /**
     * 토큰을 한 번만 쓰도록 조회와 삭제를 한꺼번에(GETDEL, 원자적으로) 한다. 같은 토큰으로 동시에 두 번 요청해도 한쪽만 성공한다. 없거나 이미 쓴 토큰이면 비어
     * 있다.
     */
    public Optional<Long> consume(String token) {
        return consumeSession(token).map(RefreshSession::userId);
    }

    /** 지우지 않고 읽는다. 재발급에서 회원을 조회하는 동안 토큰을 남겨 두려는 것이고, 한 번만 쓰는 판정은 {@link #consumeSession}이 한다. */
    public Optional<RefreshSession> findSession(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return parse(redis.opsForValue().get(key(token)));
    }

    /** {@link #consume}와 같지만 2단계 인증 시각까지 돌려준다. */
    public Optional<RefreshSession> consumeSession(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return parse(redis.opsForValue().getAndDelete(key(token)));
    }

    private static Optional<RefreshSession> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            String[] parts = value.split(":", 2);
            Instant mfaVerifiedAt =
                    parts.length == 2 ? Instant.ofEpochSecond(Long.parseLong(parts[1])) : null;
            return Optional.of(new RefreshSession(Long.parseLong(parts[0]), mfaVerifiedAt));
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
