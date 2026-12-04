package com.ubnori.realtime;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 같은 판에서 같은 회원이 이모티콘을 연달아 보내지 못하게 하는 쿨다운. Redis의 만료 시간이 곧 쿨다운이다(키가 남아 있는 동안은 보낼 수 없다). Redis에 두므로
 * 서버가 여러 대여도 같고, 키는 저절로 사라져 쌓이지 않는다.
 */
@Component
class EmoteCooldown {

    private final StringRedisTemplate redis;
    private final GameEmoteProperties properties;

    EmoteCooldown(StringRedisTemplate redis, GameEmoteProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** 중괄호는 Redis Cluster의 해시 태그다(같은 판의 키가 한 노드에 놓인다). */
    static String key(String gameId, long userId) {
        return "game:{" + gameId + "}:emote:" + userId;
    }

    /** 지금 보낼 수 있으면 쿨다운을 시작하고 {@code true}. 쿨다운 중이면 {@code false}. */
    boolean tryAcquire(String gameId, long userId) {
        return Boolean.TRUE.equals(
                redis.opsForValue().setIfAbsent(key(gameId, userId), "1", properties.cooldown()));
    }
}
