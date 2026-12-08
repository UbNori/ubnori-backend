package com.ubnori.game.state;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.redis.connection.RedisZSetCommands.ZAddArgs;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 끝났지만 아직 DB에 저장하지 않은 판의 목록({@code game:unsaved}, 점수 = 다음에 시도할 시각). 항목은 판을 끝낸 행동을 저장하는 스크립트가
 * 올린다({@link GameStateStore}). 여러 서버가 같은 판을 집을 수 있으므로 중복 저장은 DB의 유일 키가 막는다.
 */
@Component
public class FinishedGames {

    public static final String KEY = "game:unsaved";

    /** 수 기록을 지우고, 상태는 재접속한 사람이 결과를 볼 만큼만 남기고, 목록에서 뺀다. KEYS: 수 기록, 상태, 목록. ARGV: 보관 ms, 판 번호. */
    private static final RedisScript<Long> MARK_SAVED =
            RedisScript.of(
                    """
                    redis.call('del', KEYS[1])
                    redis.call('pexpire', KEYS[2], ARGV[1])
                    redis.call('zrem', KEYS[3], ARGV[2])
                    return 1
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final GameStateStore store;
    private final GameStateCodec codec;
    private final GameStateProperties properties;

    FinishedGames(
            StringRedisTemplate redis,
            GameStateStore store,
            GameStateCodec codec,
            GameStateProperties properties) {
        this.redis = redis;
        this.store = store;
        this.codec = codec;
        this.properties = properties;
    }

    /** 시도할 때가 된 판 번호를 이른 순서로 최대 {@code limit}개. */
    public List<String> due(Instant now, int limit) {
        Set<String> ids = redis.opsForZSet().rangeByScore(KEY, 0, now.toEpochMilli(), 0, limit);
        return ids == null ? List.of() : List.copyOf(ids);
    }

    /** 끝난 상태와 수 기록. 상태가 이미 지워졌으면 비어 있다. */
    public Optional<FinishedGame> find(String gameId) {
        return store.find(gameId)
                .map(
                        session -> {
                            List<String> entries =
                                    redis.opsForList().range(GameStateStore.logKey(gameId), 0, -1);
                            return new FinishedGame(
                                    session,
                                    entries == null
                                            ? List.of()
                                            : entries.stream().map(codec::decodeLog).toList());
                        });
    }

    /** DB에 저장한 판을 정리한다. 여러 번 불러도 된다. */
    public void markSaved(String gameId) {
        redis.execute(
                MARK_SAVED,
                List.of(GameStateStore.logKey(gameId), GameStateStore.key(gameId), KEY),
                String.valueOf(properties.finishedTtl().toMillis()),
                gameId);
    }

    /** 다음 시도를 늦춘다. 그사이 다른 서버가 저장해 목록에서 뺐으면 되살리지 않는다. */
    public void postpone(String gameId, Instant at) {
        redis.execute(
                (RedisCallback<Boolean>)
                        connection ->
                                connection
                                        .zSetCommands()
                                        .zAdd(
                                                redis.getStringSerializer().serialize(KEY),
                                                at.toEpochMilli(),
                                                redis.getStringSerializer().serialize(gameId),
                                                ZAddArgs.ifExists()));
    }

    /** 저장할 수 없는 판을 목록에서 뺀다. */
    public void drop(String gameId) {
        redis.opsForZSet().remove(KEY, gameId);
    }
}
