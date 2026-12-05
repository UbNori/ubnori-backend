package com.ubnori.game.state;

import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 회원이 지금 어느 판에 있는지({@code user:{회원}:game}). 판을 만들 때 두 사람 모두에게 쓴다.
 *
 * <p>끝난 판을 가리키는 키를 일일이 지우지 않는다. 읽을 때 가리키는 판이 없거나 끝났으면 그때 지운다(게으른 정리). 키 자체에도 {@code activeTtl}이 있어
 * 어떤 경우에도 영원히 남지 않는다.
 */
@Component
public class ActiveGames {

    private final StringRedisTemplate redis;
    private final GameStateStore store;
    private final GameStateProperties properties;

    ActiveGames(StringRedisTemplate redis, GameStateStore store, GameStateProperties properties) {
        this.redis = redis;
        this.store = store;
        this.properties = properties;
    }

    public static String key(long userId) {
        return "user:" + userId + ":game";
    }

    /** 두 참가자 모두 이 판에 있다고 적는다. */
    public void set(String gameId, List<Long> playerIds) {
        for (long playerId : playerIds) {
            redis.opsForValue().set(key(playerId), gameId, properties.activeTtl());
        }
    }

    /** 이 회원이 진행 중인 판의 번호. 판이 없거나 이미 끝났으면 비어 있고 기록도 지운다. */
    public Optional<String> find(long userId) {
        String gameId = redis.opsForValue().get(key(userId));
        if (gameId == null) {
            return Optional.empty();
        }
        boolean active = store.find(gameId).filter(s -> !s.game().isOver()).isPresent();
        if (!active) {
            redis.delete(key(userId));
            return Optional.empty();
        }
        return Optional.of(gameId);
    }
}
