package com.ubnori.game.state;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 진행 중인 게임 상태 저장소({@code game:{id}:state}). 진행 중이면 {@code activeTtl}, 끝났으면 {@code finishedTtl} 뒤에
 * Redis가 스스로 지운다.
 */
@Component
class GameStateStore {

    /** 아직 내 잠금일 때만 상태를 쓴다. 처리가 늦어 잠금이 만료되면 그사이 다른 요청이 상태를 바꿨을 수 있으므로, 확인과 저장을 Redis 안에서 한 번에 한다. */
    private static final RedisScript<Long> SAVE_IF_LOCKED =
            RedisScript.of(
                    """
                    if redis.call('get', KEYS[1]) ~= ARGV[1] then
                        return 0
                    end
                    redis.call('set', KEYS[2], ARGV[2], 'PX', ARGV[3])
                    return 1
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final GameStateCodec codec;
    private final GameStateProperties properties;

    GameStateStore(
            StringRedisTemplate redis, GameStateCodec codec, GameStateProperties properties) {
        this.redis = redis;
        this.codec = codec;
        this.properties = properties;
    }

    static String key(String gameId) {
        return "game:{" + gameId + "}:state";
    }

    /** 새 게임을 저장한다. 같은 번호의 게임이 이미 있으면 덮어쓰지 않고 {@code false}. */
    boolean create(GameSession session) {
        return Boolean.TRUE.equals(
                redis.opsForValue()
                        .setIfAbsent(key(session.gameId()), codec.encode(session), ttlOf(session)));
    }

    Optional<GameSession> find(String gameId) {
        return Optional.ofNullable(redis.opsForValue().get(key(gameId))).map(codec::decode);
    }

    /**
     * 잠금을 쥔 채 상태를 저장한다.
     *
     * @return 잠금이 이미 만료됐거나 남의 것이면 아무것도 쓰지 않고 {@code false}
     */
    boolean saveIfLocked(GameSession session, String lockToken) {
        Long saved =
                redis.execute(
                        SAVE_IF_LOCKED,
                        List.of(GameLock.key(session.gameId()), key(session.gameId())),
                        lockToken,
                        codec.encode(session),
                        String.valueOf(ttlOf(session).toMillis()));
        return Long.valueOf(1).equals(saved);
    }

    private Duration ttlOf(GameSession session) {
        return session.game().isOver() ? properties.finishedTtl() : properties.activeTtl();
    }
}
