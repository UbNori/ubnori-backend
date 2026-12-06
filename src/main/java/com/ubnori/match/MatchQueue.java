package com.ubnori.match;

import com.ubnori.game.state.ActiveGames;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 매칭 줄. Redis에 둔다.
 *
 * <ul>
 *   <li>{@code match:queue}: 정렬 집합. 멤버는 회원 번호, 점수는 MMR
 *   <li>{@code match:entry:{회원}}: 해시({@code mmr}, {@code universityId}, {@code since}(epoch ms)).
 *       유효 시간이 {@code queueTtl}이고 연결을 들고 있는 서버가 주기로 늘려 준다. 늘려 주지 않으면 사라져 "유령"이 줄에 남지 않는다
 * </ul>
 *
 * <p>정렬 집합 멤버는 항목이 사라져도 남을 수 있으므로, 읽을 때 항목이 없는 멤버를 지운다. 짝을 확정하는 길은 {@link #claim} 하나이며 두 사람이 모두 줄에
 * 있을 때만 둘 다 한 번에 가져간다. Redis Cluster는 지원하지 않는다(스크립트가 키를 인자로 받지 않고 이름을 이어 붙여 쓴다).
 */
@Component
class MatchQueue {

    static final String QUEUE = "match:queue";

    /** 짝 확정 표식의 유효 시간. 판을 만드는 데 걸리는 시간보다 훨씬 길게 두어 서버가 죽어도 사람이 영원히 막히지 않게 한다. */
    static final long PENDING_TTL_MS = 10_000;

    /**
     * KEYS: 줄, 항목, 판 기록, 짝 확정 표식, 방장 키. ARGV: 회원 번호, MMR, 학교 번호, since(ms), 유효 시간(ms). 판 기록이나 표식이
     * 있으면 서지 않고 빈 값을 돌려준다(이미 판에 있거나 판이 만들어지는 중이다). 아니면 이미 있으면 유효 시간만 늘리고(정렬 집합 멤버도 보장한다) 있던 값을, 없으면
     * 쓴 값을 [mmr, universityId, since]로 돌려준다.
     */
    private static final RedisScript<List> ENQUEUE =
            RedisScript.of(
                    """
                    if redis.call('exists', KEYS[3]) == 1 or redis.call('exists', KEYS[4]) == 1 then
                        return {}
                    end
                    local room = redis.call('get', KEYS[5])
                    if room and redis.call('exists', 'room:' .. room) == 1 then
                        return {}
                    end
                    if redis.call('exists', KEYS[2]) == 0 then
                        redis.call('hset', KEYS[2], 'mmr', ARGV[2], 'universityId', ARGV[3], 'since', ARGV[4])
                    end
                    redis.call('pexpire', KEYS[2], ARGV[5])
                    local mmr = redis.call('hget', KEYS[2], 'mmr')
                    redis.call('zadd', KEYS[1], mmr, ARGV[1])
                    return redis.call('hmget', KEYS[2], 'mmr', 'universityId', 'since')
                    """,
                    List.class);

    /** KEYS: 줄, 항목. ARGV: 회원 번호. 항목이나 멤버가 있었으면 1, 아니면 0. */
    private static final RedisScript<Long> LEAVE =
            RedisScript.of(
                    """
                    local a = redis.call('del', KEYS[2])
                    local b = redis.call('zrem', KEYS[1], ARGV[1])
                    if a == 1 or b == 1 then
                        return 1
                    end
                    return 0
                    """,
                    Long.class);

    /** KEYS: 항목. ARGV: 유효 시간(ms). 항목이 있을 때만 유효 시간을 다시 맞추고 1, 없으면 0(되살리지 않는다). */
    private static final RedisScript<Long> REFRESH =
            RedisScript.of(
                    """
                    if redis.call('exists', KEYS[1]) == 0 then
                        return 0
                    end
                    redis.call('pexpire', KEYS[1], ARGV[1])
                    return 1
                    """,
                    Long.class);

    /**
     * KEYS: 줄. 정렬 집합의 모든 멤버를 읽어 항목이 있는 사람을 [회원, mmr, universityId, since]를 이어 붙여 돌려주고, 항목이 없는 멤버는
     * 지운다.
     */
    private static final RedisScript<List> READ_ALL =
            RedisScript.of(
                    """
                    local out = {}
                    local members = redis.call('zrange', KEYS[1], 0, -1)
                    for _, id in ipairs(members) do
                        local v = redis.call('hmget', 'match:entry:' .. id, 'mmr', 'universityId', 'since')
                        if v[1] then
                            table.insert(out, id)
                            table.insert(out, v[1])
                            table.insert(out, v[2])
                            table.insert(out, v[3])
                        else
                            redis.call('zrem', KEYS[1], id)
                        end
                    end
                    return out
                    """,
                    List.class);

    /** KEYS: 줄, 항목 a, 항목 b. ARGV: a, b. 두 항목과 두 멤버가 모두 있을 때만 전부 지우고 1, 아니면 아무것도 건드리지 않고 0. */
    private static final RedisScript<Long> CLAIM =
            RedisScript.of(
                    """
                    if redis.call('exists', KEYS[2]) == 0 or redis.call('exists', KEYS[3]) == 0 then
                        return 0
                    end
                    if not redis.call('zscore', KEYS[1], ARGV[1]) or not redis.call('zscore', KEYS[1], ARGV[2]) then
                        return 0
                    end
                    redis.call('del', KEYS[2], KEYS[3])
                    redis.call('zrem', KEYS[1], ARGV[1], ARGV[2])
                    redis.call('set', 'match:pending:' .. ARGV[1], '1', 'PX', ARGV[3])
                    redis.call('set', 'match:pending:' .. ARGV[2], '1', 'PX', ARGV[3])
                    return 1
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final MatchProperties properties;

    MatchQueue(StringRedisTemplate redis, MatchProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    static String entryKey(long userId) {
        return "match:entry:" + userId;
    }

    static String pendingKey(long userId) {
        return "match:pending:" + userId;
    }

    /**
     * 줄에 세운다. 이미 서 있으면 그 사람의 기존 항목(since 포함)을 돌려주고 유효 시간만 늘린다.
     *
     * @return 이미 판이 있거나 판이 만들어지는 중이라 서지 못했으면 비어 있다
     */
    Optional<Waiter> enqueue(Waiter waiter) {
        List<?> stored =
                redis.execute(
                        ENQUEUE,
                        List.of(
                                QUEUE,
                                entryKey(waiter.userId()),
                                ActiveGames.key(waiter.userId()),
                                pendingKey(waiter.userId()),
                                RoomStore.hostKey(waiter.userId())),
                        String.valueOf(waiter.userId()),
                        String.valueOf(waiter.mmr()),
                        String.valueOf(waiter.universityId()),
                        String.valueOf(waiter.since().toEpochMilli()),
                        String.valueOf(properties.queueTtl().toMillis()));
        if (stored == null || stored.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(
                new Waiter(
                        waiter.userId(),
                        Long.parseLong(String.valueOf(stored.get(1))),
                        Integer.parseInt(String.valueOf(stored.get(0))),
                        Instant.ofEpochMilli(Long.parseLong(String.valueOf(stored.get(2))))));
    }

    /** 원래 {@code since} 그대로 줄에 되돌린다(판 생성에 실패해 보상할 때). 이미 판이 있는 사람은 되돌리지 않는다. */
    void restore(Waiter waiter) {
        enqueue(waiter);
    }

    boolean leave(long userId) {
        Long left = redis.execute(LEAVE, List.of(QUEUE, entryKey(userId)), String.valueOf(userId));
        return Long.valueOf(1).equals(left);
    }

    /** 있는 항목만 유효 시간을 다시 맞춘다. */
    boolean refresh(long userId) {
        Long refreshed =
                redis.execute(
                        REFRESH,
                        List.of(entryKey(userId)),
                        String.valueOf(properties.queueTtl().toMillis()));
        return Long.valueOf(1).equals(refreshed);
    }

    Optional<Waiter> find(long userId) {
        List<Object> fields =
                redis.<String, Object>opsForHash()
                        .multiGet(entryKey(userId), List.of("mmr", "universityId", "since"));
        if (fields.get(0) == null) {
            return Optional.empty();
        }
        return Optional.of(
                new Waiter(
                        userId,
                        Long.parseLong(String.valueOf(fields.get(1))),
                        Integer.parseInt(String.valueOf(fields.get(0))),
                        Instant.ofEpochMilli(Long.parseLong(String.valueOf(fields.get(2))))));
    }

    /** 오래 기다린 순(같으면 회원 번호 순)으로 최대 {@code limit}명. 항목이 사라진 멤버는 지우고 건너뛴다. */
    List<Waiter> waiters(int limit) {
        List<?> flat = redis.execute(READ_ALL, List.of(QUEUE));
        List<Waiter> all = new ArrayList<>();
        for (int i = 0; i + 3 < flat.size(); i += 4) {
            all.add(
                    new Waiter(
                            Long.parseLong(String.valueOf(flat.get(i))),
                            Long.parseLong(String.valueOf(flat.get(i + 2))),
                            Integer.parseInt(String.valueOf(flat.get(i + 1))),
                            Instant.ofEpochMilli(Long.parseLong(String.valueOf(flat.get(i + 3))))));
        }
        all.sort(Comparator.comparing(Waiter::since).thenComparingLong(Waiter::userId));
        return all.size() > limit ? new ArrayList<>(all.subList(0, limit)) : all;
    }

    /** 두 사람이 모두 줄에 있을 때만 둘 다 가져간다. 동시에 여럿이 불러도 성공은 한 번이다. */
    boolean claim(long a, long b) {
        Long claimed =
                redis.execute(
                        CLAIM,
                        List.of(QUEUE, entryKey(a), entryKey(b)),
                        String.valueOf(a),
                        String.valueOf(b),
                        String.valueOf(PENDING_TTL_MS));
        return Long.valueOf(1).equals(claimed);
    }

    /** 짝이 확정돼 판을 만드는 중인지. */
    boolean isPending(long userId) {
        return Boolean.TRUE.equals(redis.hasKey(pendingKey(userId)));
    }

    /** 이 회원이 만들어 둔 친선전 방이 있는가. 방장 키가 가리키는 방이 실제로 있을 때만 그렇다(어긋난 방장 키는 세지 않는다). */
    boolean hasRoom(long userId) {
        String code = redis.opsForValue().get(RoomStore.hostKey(userId));
        return code != null && Boolean.TRUE.equals(redis.hasKey(RoomStore.roomKey(code)));
    }

    /** "짝 확정 중" 표식이 사라질 때까지 25ms마다 보며 최대 {@code max}를 기다린다. 이미 없으면 곧바로 돌아온다. */
    void awaitNotPending(long userId, java.time.Duration max) {
        long deadline = System.nanoTime() + max.toNanos();
        while (isPending(userId) && System.nanoTime() < deadline) {
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 판이 만들어졌거나 되돌려져 "짝 확정 중"이 끝났다. */
    void clearPending(long... userIds) {
        for (long userId : userIds) {
            redis.delete(pendingKey(userId));
        }
    }
}
