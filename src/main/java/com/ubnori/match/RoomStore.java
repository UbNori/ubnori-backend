package com.ubnori.match;

import com.ubnori.game.state.ActiveGames;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 친선전 방. Redis에 둔다.
 *
 * <ul>
 *   <li>{@code room:{코드}}: 해시({@code hostId}, {@code createdAt}(epoch ms)). 유효 시간이 {@code ttl}이다
 *   <li>{@code user:{방장}:room}: 방장의 방 코드. 방과 같은 유효 시간이다
 * </ul>
 *
 * <p>두 키는 한 스크립트에서 같은 유효 시간으로 쓰고 함께 지운다. 방에 들어오는 길은 {@link #join} 하나이며, 그 스크립트가 "방 소비"와 "두 사람에게 짝
 * 확정 중 표식 쓰기"를 한 번에 해 같은 방에 두 사람이 들어오지 못한다. 한 사람은 판·빠른 대전 줄·방 중 하나에만 있다. 검사와 쓰기는 같은 스크립트 안에서 한다.
 * Redis Cluster는 지원하지 않는다(스크립트가 키 이름을 이어 붙여 쓴다).
 */
@Component
class RoomStore {

    private static final int OK = 1;
    private static final int CODE_TAKEN_RESULT = -1;
    private static final int IN_GAME_RESULT = 2;
    private static final int IN_QUEUE_RESULT = 3;
    private static final int OWN_ROOM_RESULT = 4;
    private static final int HAS_ROOM_RESULT = 5;

    /**
     * KEYS: 방, 방장 키, 방장의 판 기록, 방장의 줄 항목, 방장의 짝 확정 표식. ARGV: 방장, 코드, 만든 시각(ms), 유효 시간(ms). 코드가 이미
     * 쓰이면 -1, 판이 있으면 2, 줄이나 표식이 있으면 3, 아니면 방장의 이전 방을 지우고 새 방을 써서 1.
     */
    private static final RedisScript<Long> CREATE =
            RedisScript.of(
                    """
                    if redis.call('exists', KEYS[3]) == 1 then
                        return 2
                    end
                    if redis.call('exists', KEYS[4]) == 1 or redis.call('exists', KEYS[5]) == 1 then
                        return 3
                    end
                    if redis.call('exists', KEYS[1]) == 1 then
                        return -1
                    end
                    local old = redis.call('get', KEYS[2])
                    if old then
                        redis.call('del', 'room:' .. old)
                    end
                    redis.call('hset', KEYS[1], 'hostId', ARGV[1], 'createdAt', ARGV[3])
                    redis.call('pexpire', KEYS[1], ARGV[4])
                    redis.call('set', KEYS[2], ARGV[2], 'PX', ARGV[4])
                    return 1
                    """,
                    Long.class);

    /**
     * KEYS: 방, 손님의 판 기록, 손님의 줄 항목, 손님의 짝 확정 표식, 손님의 방장 키. ARGV: 손님, 표식 유효 시간(ms), 코드. 방장 키가 이 코드를
     * 가리키지 않거나 방장에게 판·줄·표식이 있으면 방장이 그대로가 아니므로 0(없음)이다. 거절이면 [코드]만 돌려주고 아무것도 쓰지 않는다(0 없음, 4 자기 방, 2
     * 판, 3 줄·표식, 5 손님에게 방이 있음). 통과하면 방과 방장 키를 지우고 두 사람에게 표식을 써서 [1, 방장, 만든 시각, 남은 시간(ms)].
     */
    private static final RedisScript<List> JOIN =
            RedisScript.of(
                    """
                    if redis.call('exists', KEYS[1]) == 0 then
                        return {0}
                    end
                    local host = redis.call('hget', KEYS[1], 'hostId')
                    if host == ARGV[1] then
                        return {4}
                    end
                    if redis.call('get', 'user:' .. host .. ':room') ~= ARGV[3]
                            or redis.call('exists', 'user:' .. host .. ':game') == 1
                            or redis.call('exists', 'match:entry:' .. host) == 1
                            or redis.call('exists', 'match:pending:' .. host) == 1 then
                        return {0}
                    end
                    if redis.call('exists', KEYS[2]) == 1 then
                        return {2}
                    end
                    if redis.call('exists', KEYS[3]) == 1 or redis.call('exists', KEYS[4]) == 1 then
                        return {3}
                    end
                    local own = redis.call('get', KEYS[5])
                    if own and redis.call('exists', 'room:' .. own) == 1 then
                        return {5}
                    end
                    local createdAt = redis.call('hget', KEYS[1], 'createdAt')
                    local left = redis.call('pttl', KEYS[1])
                    redis.call('del', KEYS[1])
                    redis.call('del', 'user:' .. host .. ':room')
                    redis.call('set', 'match:pending:' .. host, '1', 'PX', ARGV[2])
                    redis.call('set', 'match:pending:' .. ARGV[1], '1', 'PX', ARGV[2])
                    return {1, host, createdAt, left}
                    """,
                    List.class);

    /**
     * KEYS: 방, 방장 키. ARGV: 방장, 코드, 만든 시각(ms), 남은 시간(ms). 남은 시간이 없거나 방이 이미 있거나 방장에게 다른 방이 있으면 아무것도
     * 쓰지 않고 0, 아니면 남은 시간 그대로 되살려 1.
     */
    private static final RedisScript<Long> RESTORE =
            RedisScript.of(
                    """
                    if tonumber(ARGV[4]) <= 0 then
                        return 0
                    end
                    if redis.call('exists', KEYS[1]) == 1 then
                        return 0
                    end
                    local current = redis.call('get', KEYS[2])
                    if current and redis.call('exists', 'room:' .. current) == 1 then
                        return 0
                    end
                    redis.call('hset', KEYS[1], 'hostId', ARGV[1], 'createdAt', ARGV[3])
                    redis.call('pexpire', KEYS[1], ARGV[4])
                    redis.call('set', KEYS[2], ARGV[2], 'PX', ARGV[4])
                    return 1
                    """,
                    Long.class);

    /** KEYS: 방장 키. 방장 키가 가리키는 방과 방장 키를 지운다. 방이 있었으면 1, 아니면 0(어긋난 방장 키만 있었어도 지운다). */
    private static final RedisScript<Long> CANCEL =
            RedisScript.of(
                    """
                    local code = redis.call('get', KEYS[1])
                    if not code then
                        return 0
                    end
                    local existed = redis.call('del', 'room:' .. code)
                    redis.call('del', KEYS[1])
                    return existed
                    """,
                    Long.class);

    /** KEYS: 방장 키. ARGV: 코드. 방장 키가 아직 그 코드를 가리키고 그 방이 없을 때만 방장 키를 지운다(그사이 새로 쓴 키는 건드리지 않는다). */
    private static final RedisScript<Long> FORGET_DANGLING =
            RedisScript.of(
                    """
                    if redis.call('get', KEYS[1]) == ARGV[1] and redis.call('exists', 'room:' .. ARGV[1]) == 0 then
                        return redis.call('del', KEYS[1])
                    end
                    return 0
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final RoomProperties properties;

    RoomStore(StringRedisTemplate redis, RoomProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    static String roomKey(String code) {
        return "room:" + code;
    }

    static String hostKey(long userId) {
        return "user:" + userId + ":room";
    }

    /**
     * 방 하나.
     *
     * @param remaining 남은 유효 시간
     */
    record Room(String code, long hostId, Instant createdAt, Duration remaining) {}

    enum Created {
        CREATED,
        CODE_TAKEN,
        IN_GAME,
        IN_QUEUE
    }

    enum JoinStatus {
        JOINED,
        NOT_FOUND,
        OWN_ROOM,
        IN_GAME,
        IN_QUEUE,
        HAS_ROOM
    }

    /**
     * 입장 결과.
     *
     * @param room {@link JoinStatus#JOINED}일 때만 있다. {@code remaining}은 방이 소비된 순간 남은 시간이다
     */
    record Joined(JoinStatus status, Room room) {}

    /**
     * 방을 만든다. 방장에게 이전 방이 있으면 지우고 바꾼다.
     *
     * @return 판이나 줄에 있으면 만들지 않고 아무것도 쓰지 않는다. 코드가 이미 쓰이면 {@link Created#CODE_TAKEN}이라 다른 코드로 다시 해야
     *     한다
     */
    Created create(long hostId, String code, Instant createdAt) {
        Long result =
                redis.execute(
                        CREATE,
                        List.of(
                                roomKey(code),
                                hostKey(hostId),
                                ActiveGames.key(hostId),
                                MatchQueue.entryKey(hostId),
                                MatchQueue.pendingKey(hostId)),
                        String.valueOf(hostId),
                        code,
                        String.valueOf(createdAt.toEpochMilli()),
                        String.valueOf(properties.ttl().toMillis()));
        return switch (result == null ? 0 : result.intValue()) {
            case OK -> Created.CREATED;
            case CODE_TAKEN_RESULT -> Created.CODE_TAKEN;
            case IN_GAME_RESULT -> Created.IN_GAME;
            case IN_QUEUE_RESULT -> Created.IN_QUEUE;
            default -> throw new IllegalStateException("방을 만드는 스크립트가 알 수 없는 값을 돌려줬다: " + result);
        };
    }

    Optional<Room> find(String code) {
        Map<Object, Object> fields = redis.opsForHash().entries(roomKey(code));
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        Long left = redis.getExpire(roomKey(code), TimeUnit.MILLISECONDS);
        if (left == null || left <= 0) {
            return Optional.empty(); // 읽는 사이 만료됐다
        }
        return Optional.of(
                new Room(
                        code,
                        Long.parseLong(String.valueOf(fields.get("hostId"))),
                        Instant.ofEpochMilli(
                                Long.parseLong(String.valueOf(fields.get("createdAt")))),
                        Duration.ofMillis(left)));
    }

    /** 방장의 방. 방장 키가 가리키는 방이 없거나 다른 사람의 방이면 어긋난 방장 키를 지우고 비어 있다. */
    Optional<Room> findByHost(long hostId) {
        String code = redis.opsForValue().get(hostKey(hostId));
        if (code == null) {
            return Optional.empty();
        }
        Optional<Room> room = find(code).filter(r -> r.hostId() == hostId);
        if (room.isEmpty()) {
            redis.execute(FORGET_DANGLING, List.of(hostKey(hostId)), code);
        }
        return room;
    }

    /**
     * 손님이 방에 들어온다. 성공하면 방이 소비되고 방장과 손님에게 "짝 확정 중" 표식이 쓰인다. 거절이면 아무것도 쓰지 않아 방은 그대로다.
     *
     * @param code 이미 {@link RoomCodes#normalize}를 거친 코드
     */
    Joined join(String code, long guestId) {
        List<?> result =
                redis.execute(
                        JOIN,
                        List.of(
                                roomKey(code),
                                ActiveGames.key(guestId),
                                MatchQueue.entryKey(guestId),
                                MatchQueue.pendingKey(guestId),
                                hostKey(guestId)),
                        String.valueOf(guestId),
                        String.valueOf(MatchQueue.PENDING_TTL_MS),
                        code);
        if (result == null || result.isEmpty()) {
            throw new IllegalStateException("방에 들어오는 스크립트가 빈 값을 돌려줬다");
        }
        int status = Integer.parseInt(String.valueOf(result.get(0)));
        return switch (status) {
            case OK ->
                    new Joined(
                            JoinStatus.JOINED,
                            new Room(
                                    code,
                                    Long.parseLong(String.valueOf(result.get(1))),
                                    Instant.ofEpochMilli(
                                            Long.parseLong(String.valueOf(result.get(2)))),
                                    Duration.ofMillis(
                                            Math.max(
                                                    0,
                                                    Long.parseLong(
                                                            String.valueOf(result.get(3)))))));
            case 0 -> new Joined(JoinStatus.NOT_FOUND, null);
            case OWN_ROOM_RESULT -> new Joined(JoinStatus.OWN_ROOM, null);
            case IN_GAME_RESULT -> new Joined(JoinStatus.IN_GAME, null);
            case IN_QUEUE_RESULT -> new Joined(JoinStatus.IN_QUEUE, null);
            case HAS_ROOM_RESULT -> new Joined(JoinStatus.HAS_ROOM, null);
            default -> throw new IllegalStateException("방에 들어오는 스크립트가 알 수 없는 값을 돌려줬다: " + status);
        };
    }

    /**
     * 소비된 방을 남은 유효 시간 그대로 되살린다(판 생성에 실패해 보상할 때).
     *
     * @return 남은 시간이 없거나 방 또는 방장의 다른 방이 이미 있으면 아무것도 쓰지 않고 false
     */
    boolean restore(Room room) {
        Long restored =
                redis.execute(
                        RESTORE,
                        List.of(roomKey(room.code()), hostKey(room.hostId())),
                        String.valueOf(room.hostId()),
                        room.code(),
                        String.valueOf(room.createdAt().toEpochMilli()),
                        String.valueOf(room.remaining().toMillis()));
        return Long.valueOf(1).equals(restored);
    }

    /** 방장의 방을 지운다. 방이 있었으면 true. */
    boolean cancel(long hostId) {
        Long cancelled = redis.execute(CANCEL, List.of(hostKey(hostId)));
        return Long.valueOf(1).equals(cancelled);
    }
}
