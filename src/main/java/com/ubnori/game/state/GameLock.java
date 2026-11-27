package com.ubnori.game.state;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 게임 하나에 한 번에 한 요청만 들어오게 하는 잠금({@code game:{id}:lock}). Redis에 두므로 서버가 여러 대여도 통한다.
 *
 * <p>잠금마다 무작위 토큰을 값으로 넣어, 자기가 건 잠금만 푼다. 처리가 늦어 잠금이 만료된 뒤 다른 요청이 새로 잠갔을 때 남의 잠금을 풀면 안 되기 때문이다. 만료된
 * 잠금으로 상태를 덮어쓰는 것은 {@link GameStateStore#saveIfLocked}가 막는다.
 */
@Component
class GameLock {

    private static final Duration RETRY_INTERVAL = Duration.ofMillis(20);

    /** 토큰이 같을 때만 지운다. 확인과 삭제 사이에 다른 요청이 끼어들 수 없게 Redis 안에서 한 번에 한다. */
    private static final RedisScript<Long> RELEASE =
            RedisScript.of(
                    """
                    if redis.call('get', KEYS[1]) == ARGV[1] then
                        return redis.call('del', KEYS[1])
                    end
                    return 0
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final GameStateProperties properties;

    GameLock(StringRedisTemplate redis, GameStateProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** 중괄호는 Redis Cluster의 해시 태그다. 같은 게임의 잠금과 상태가 같은 노드에 놓여 한 스크립트에서 함께 다룰 수 있다. */
    static String key(String gameId) {
        return "game:{" + gameId + "}:lock";
    }

    /** 잠근다. {@code lockWait} 안에 잠그지 못하면 비어 있다. 돌려준 토큰은 {@link #release}에 넘긴다. */
    Optional<String> acquire(String gameId) {
        String token = UUID.randomUUID().toString();
        long deadline = System.nanoTime() + properties.lockWait().toNanos();
        while (true) {
            if (Boolean.TRUE.equals(
                    redis.opsForValue().setIfAbsent(key(gameId), token, properties.lockTtl()))) {
                return Optional.of(token);
            }
            if (System.nanoTime() >= deadline) {
                return Optional.empty();
            }
            try {
                Thread.sleep(RETRY_INTERVAL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
    }

    /** 이 토큰으로 건 잠금이 남아 있으면 푼다. */
    void release(String gameId, String token) {
        redis.execute(RELEASE, List.of(key(gameId)), token);
    }
}
