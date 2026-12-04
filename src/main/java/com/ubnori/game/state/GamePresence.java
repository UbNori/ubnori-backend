package com.ubnori.game.state;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 판 접속 기록. <b>접속 중</b>이란 그 회원이 그 판의 토픽({@code /topic/games/{id}})을 구독한 연결이 하나 이상 살아 있다는 뜻이다. 탭이 둘이면
 * 둘 다 닫아야 이탈이다.
 *
 * <p>Redis 정렬 집합 {@code game:{id}:presence}에 멤버 {@code 회원번호|연결번호}를, 점수에 만료 시각(epoch 밀리초)을 둔다. 각 서버가
 * 자기 연결의 만료 시각을 주기로 늘려 주므로, 서버가 죽어 연결 종료를 알리지 못해도 그 서버의 기록은 {@code ttl} 뒤에 저절로 접속 중이 아니게 된다. 접속 여부는
 * "만료되지 않은 멤버가 있는가"다.
 *
 * <p>접속 상태가 바뀌는 순간({@link Change})에는 같은 스크립트 안에서 그 자리의 이탈 마감({@code ABSENT} 항목)을 지우거나 올린다. 서버가 죽어
 * 기록이 저절로 만료된 경우에는 이탈 마감이 올라가지 않는다. 그 판은 시간 초과의 연속(기권패)으로 끝난다.
 */
@Component
public class GamePresence {

    /** 접속 상태가 어떻게 바뀌었는지. */
    public enum Change {
        /** 접속 중인 사람의 수가 달라지지 않았다. */
        NONE,
        /** 이 회원이 접속 중이 아니다가 접속 중이 됐다. */
        JOINED,
        /** 이 회원이 접속 중이다가 접속 중이 아니게 됐다. */
        LEFT
    }

    /** 만료되지 않은 연결 기록 중 이 회원 것이 있는지 알려 주는 공통 조각. KEYS[1]=접속 기록. ARGV[1]=회원 번호, ARGV[2]=지금(ms). */
    private static final String PRESENT_FN =
            """
            local function present()
                local members = redis.call('zrangebyscore', KEYS[1], '(' .. ARGV[2], '+inf')
                local prefix = ARGV[1] .. '|'
                for _, m in ipairs(members) do
                    if string.sub(m, 1, #prefix) == prefix then
                        return true
                    end
                end
                return false
            end
            """;

    /**
     * KEYS: 접속 기록, 마감 색인. ARGV: 회원 번호, 지금(ms), 멤버, 만료(ms), 기록 보관(ms), 이탈 항목. 이 회원이 새로 접속 중이 되면 이탈
     * 항목을 지우고 1, 아니면 0.
     */
    private static final RedisScript<Long> JOIN =
            RedisScript.of(
                    PRESENT_FN
                            + """
                            redis.call('zremrangebyscore', KEYS[1], '-inf', ARGV[2])
                            local was = present()
                            redis.call('zadd', KEYS[1], ARGV[4], ARGV[3])
                            redis.call('pexpire', KEYS[1], ARGV[5])
                            if was then
                                return 0
                            end
                            redis.call('zrem', KEYS[2], ARGV[6])
                            return 1
                            """,
                    Long.class);

    /**
     * KEYS: 접속 기록, 마감 색인. ARGV: 회원 번호, 지금(ms), 멤버, 이탈 마감(ms, 빈 문자열이면 올리지 않는다), 이탈 항목. 이 회원이 접속 중이다가
     * 아니게 되면 이탈 항목을 올리고 1, 아니면 0.
     */
    private static final RedisScript<Long> LEAVE =
            RedisScript.of(
                    PRESENT_FN
                            + """
                            local was = present()
                            redis.call('zrem', KEYS[1], ARGV[3])
                            if was and not present() and ARGV[4] ~= '' then
                                redis.call('zadd', KEYS[2], ARGV[4], ARGV[5])
                                return 1
                            end
                            return 0
                            """,
                    Long.class);

    /** KEYS: 접속 기록. ARGV: 멤버, 만료(ms), 기록 보관(ms). 이미 기록이 있는 멤버만 갱신한다(나간 연결을 되살리지 않는다). */
    private static final RedisScript<Long> REFRESH =
            RedisScript.of(
                    """
                    if redis.call('zscore', KEYS[1], ARGV[1]) == false then
                        return 0
                    end
                    redis.call('zadd', KEYS[1], ARGV[2], ARGV[1])
                    redis.call('pexpire', KEYS[1], ARGV[3])
                    return 1
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final GameStateStore store;
    private final GameStateProperties stateProperties;
    private final GamePresenceProperties properties;
    private final Clock clock;

    GamePresence(
            StringRedisTemplate redis,
            GameStateStore store,
            GameStateProperties stateProperties,
            GamePresenceProperties properties,
            Clock clock) {
        this.redis = redis;
        this.store = store;
        this.stateProperties = stateProperties;
        this.properties = properties;
        this.clock = clock;
    }

    static String key(String gameId) {
        return "game:{" + gameId + "}:presence";
    }

    private static String member(long userId, String sessionId) {
        return userId + "|" + sessionId;
    }

    private long nowMillis() {
        return clock.instant().toEpochMilli();
    }

    /**
     * 연결 하나가 이 판을 구독했다. 같은 연결이 다시 와도 한 연결로 센다.
     *
     * @return 이 회원이 새로 접속 중이 되면 {@link Change#JOINED}. 판이 없거나 끝났거나 참가자가 아니면 아무것도 쓰지 않고 {@link
     *     Change#NONE}
     */
    public Change join(String gameId, long userId, String sessionId) {
        OptionalInt seat = activeSeat(gameId, userId);
        if (seat.isEmpty()) {
            return Change.NONE;
        }
        long now = nowMillis();
        Long joined =
                redis.execute(
                        JOIN,
                        List.of(key(gameId), DeadlineIndex.KEY),
                        String.valueOf(userId),
                        String.valueOf(now),
                        member(userId, sessionId),
                        String.valueOf(now + properties.ttl().toMillis()),
                        String.valueOf(stateProperties.activeTtl().toMillis()),
                        DeadlineIndex.absentMember(gameId, seat.getAsInt()));
        return Long.valueOf(1).equals(joined) ? Change.JOINED : Change.NONE;
    }

    /**
     * 연결 하나가 이 판의 구독을 끝냈다(구독 해제 또는 연결 종료).
     *
     * @return 이 회원이 더는 접속 중이 아니면 {@link Change#LEFT}이고 그 자리의 이탈 마감을 {@code grace} 뒤로 올린다. 끝났거나 없는
     *     판이면 기록만 지우고 {@link Change#NONE}
     */
    public Change leave(String gameId, long userId, String sessionId) {
        OptionalInt seat = activeSeat(gameId, userId);
        long now = nowMillis();
        Long left =
                redis.execute(
                        LEAVE,
                        List.of(key(gameId), DeadlineIndex.KEY),
                        String.valueOf(userId),
                        String.valueOf(now),
                        member(userId, sessionId),
                        seat.isEmpty() ? "" : String.valueOf(now + properties.grace().toMillis()),
                        DeadlineIndex.absentMember(gameId, seat.orElse(0)));
        return Long.valueOf(1).equals(left) ? Change.LEFT : Change.NONE;
    }

    /** 이 연결 기록의 만료 시각을 지금부터 {@code ttl} 뒤로 늘린다. 이미 지워진 연결은 되살리지 않는다. */
    public void refresh(String gameId, long userId, String sessionId) {
        redis.execute(
                REFRESH,
                List.of(key(gameId)),
                member(userId, sessionId),
                String.valueOf(nowMillis() + properties.ttl().toMillis()),
                String.valueOf(stateProperties.activeTtl().toMillis()));
    }

    /** 이 회원이 지금 접속 중인지(만료되지 않은 연결 기록이 있는지). */
    public boolean isPresent(String gameId, long userId) {
        Set<String> members =
                redis.opsForZSet()
                        .rangeByScore(key(gameId), nowMillis() + 0.5, Double.POSITIVE_INFINITY);
        if (members == null) {
            return false;
        }
        String prefix = userId + "|";
        return members.stream().anyMatch(m -> m.startsWith(prefix));
    }

    /** 자리 순서대로 접속 중인지. */
    public boolean[] connected(String gameId, List<Long> playerIds) {
        boolean[] result = new boolean[playerIds.size()];
        for (int seat = 0; seat < result.length; seat += 1) {
            result[seat] = isPresent(gameId, playerIds.get(seat));
        }
        return result;
    }

    /** 진행 중인 판에서 이 회원의 자리. 판이 없거나 끝났거나 참가자가 아니면 비어 있다. */
    private OptionalInt activeSeat(String gameId, long userId) {
        Optional<GameSession> session = store.find(gameId);
        if (session.isEmpty() || session.get().game().isOver()) {
            return OptionalInt.empty();
        }
        return session.get().seatOf(userId);
    }
}
