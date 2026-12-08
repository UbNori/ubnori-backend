package com.ubnori.game.state;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 진행 중인 게임 상태 저장소({@code game:{id}:state})와 수 기록({@code game:{id}:log}). 진행 중이면 {@code activeTtl}
 * 뒤에 Redis가 스스로 지운다. 판이 끝나면 DB에 저장할 때까지 {@code unsavedTtl}만큼 두고 {@link FinishedGames}의 목록에 올린다.
 */
@Component
class GameStateStore {

    /**
     * 아직 내 잠금일 때만 상태를 쓰고, <b>같은 스크립트 안에서</b> 마감 색인을 맞춘다. 처리가 늦어 잠금이 만료되면 그사이 다른 요청이 상태를 바꿨을 수 있으므로,
     * 확인과 저장을 Redis 안에서 한 번에 한다. 상태와 색인이 따로 바뀌는 순간이 없어야 색인이 상태보다 앞서거나 뒤처지지 않는다.
     *
     * <p>수 기록도 같은 스크립트에서 덧붙인다. 저장이 거절되면 수도 남지 않는다.
     *
     * <p>KEYS: 잠금, 상태, 색인, 수 기록, 저장 대기 목록. ARGV: 토큰, 상태 JSON, 보관 ms, 끝남(1/0), 차례 항목, 차례 점수(없으면 빈
     * 문자열), 이탈 항목 둘, 수 기록 항목, 행동 시각 ms, 판 번호.
     */
    private static final RedisScript<Long> SAVE_IF_LOCKED =
            RedisScript.of(
                    """
                    if redis.call('get', KEYS[1]) ~= ARGV[1] then
                        return 0
                    end
                    redis.call('set', KEYS[2], ARGV[2], 'PX', ARGV[3])
                    redis.call('rpush', KEYS[4], ARGV[9])
                    redis.call('pexpire', KEYS[4], ARGV[3])
                    if ARGV[4] == '1' then
                        redis.call('zrem', KEYS[3], ARGV[5], ARGV[7], ARGV[8])
                        redis.call('zadd', KEYS[5], ARGV[10], ARGV[11])
                    elseif ARGV[6] ~= '' then
                        redis.call('zadd', KEYS[3], ARGV[6], ARGV[5])
                    else
                        redis.call('zrem', KEYS[3], ARGV[5])
                    end
                    return 1
                    """,
                    Long.class);

    /**
     * 없을 때만 상태를 만들고 마감 색인을 올린다. KEYS: 상태, 색인, 수 기록. ARGV: 상태 JSON, 보관 ms, 차례 항목, 차례 점수(없으면 빈 문자열),
     * 이탈 점수(없으면 빈 문자열), 이탈 항목 둘, 시작 항목(없으면 빈 문자열).
     */
    private static final RedisScript<Long> CREATE =
            RedisScript.of(
                    """
                    if redis.call('exists', KEYS[1]) == 1 then
                        return 0
                    end
                    redis.call('set', KEYS[1], ARGV[1], 'PX', ARGV[2])
                    if ARGV[8] ~= '' then
                        redis.call('rpush', KEYS[3], ARGV[8])
                        redis.call('pexpire', KEYS[3], ARGV[2])
                    end
                    if ARGV[4] ~= '' then
                        redis.call('zadd', KEYS[2], ARGV[4], ARGV[3])
                    end
                    if ARGV[5] ~= '' then
                        redis.call('zadd', KEYS[2], ARGV[5], ARGV[6])
                        redis.call('zadd', KEYS[2], ARGV[5], ARGV[7])
                    end
                    return 1
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final GameStateCodec codec;
    private final GameStateProperties properties;
    private final GameTurnProperties turnProperties;
    private final GameRecordProperties recordProperties;

    GameStateStore(
            StringRedisTemplate redis,
            GameStateCodec codec,
            GameStateProperties properties,
            GameTurnProperties turnProperties,
            GameRecordProperties recordProperties) {
        this.redis = redis;
        this.codec = codec;
        this.properties = properties;
        this.turnProperties = turnProperties;
        this.recordProperties = recordProperties;
    }

    static String key(String gameId) {
        return "game:{" + gameId + "}:state";
    }

    static String logKey(String gameId) {
        return "game:{" + gameId + "}:log";
    }

    /** 이탈 마감과 시작 기록 없이 새 게임을 저장한다({@link #create(GameSession, Instant, GameLogEntry)} 참고). */
    boolean create(GameSession session) {
        return create(session, null, null);
    }

    /**
     * 새 게임을 저장하고 같은 스크립트로 마감 색인을 올린다. 같은 번호의 게임이 이미 있으면 아무것도 쓰지 않고 {@code false}.
     *
     * @param absentDue 두 자리의 이탈 마감(접속한 사람이 없을 때 기권패가 되는 시각). {@code null}이면 올리지 않는다
     * @param start 수 기록의 첫 항목. {@code null}이면 남기지 않는다
     */
    boolean create(GameSession session, Instant absentDue, GameLogEntry start) {
        String id = session.gameId();
        Long created =
                redis.execute(
                        CREATE,
                        List.of(key(id), DeadlineIndex.KEY, logKey(id)),
                        codec.encode(session),
                        String.valueOf(ttlOf(session).toMillis()),
                        DeadlineIndex.turnMember(id),
                        turnScore(session),
                        absentDue == null ? "" : String.valueOf(absentDue.toEpochMilli()),
                        DeadlineIndex.absentMember(id, 0),
                        DeadlineIndex.absentMember(id, 1),
                        start == null ? "" : codec.encodeLog(start));
        return Long.valueOf(1).equals(created);
    }

    Optional<GameSession> find(String gameId) {
        return Optional.ofNullable(redis.opsForValue().get(key(gameId))).map(codec::decode);
    }

    /**
     * 잠금을 쥔 채 상태를 저장한다.
     *
     * @return 잠금이 이미 만료됐거나 남의 것이면 아무것도 쓰지 않고 {@code false}
     */
    boolean saveIfLocked(GameSession session, String lockToken, GameLogEntry entry) {
        String id = session.gameId();
        boolean over = session.game().isOver();
        Long saved =
                redis.execute(
                        SAVE_IF_LOCKED,
                        List.of(
                                GameLock.key(id),
                                key(id),
                                DeadlineIndex.KEY,
                                logKey(id),
                                FinishedGames.KEY),
                        lockToken,
                        codec.encode(session),
                        String.valueOf(
                                (over ? recordProperties.unsavedTtl() : properties.activeTtl())
                                        .toMillis()),
                        over ? "1" : "0",
                        DeadlineIndex.turnMember(id),
                        turnScore(session),
                        DeadlineIndex.absentMember(id, 0),
                        DeadlineIndex.absentMember(id, 1),
                        codec.encodeLog(entry),
                        String.valueOf(entry.at().toEpochMilli()),
                        id);
        return Long.valueOf(1).equals(saved);
    }

    /** 서버가 대신 행동하는 시각(마감 + 허용 시간)의 색인 점수. 마감이 없으면 빈 문자열. */
    private String turnScore(GameSession session) {
        if (session.turnDeadline() == null || session.game().isOver()) {
            return "";
        }
        return String.valueOf(session.turnDeadline().plus(turnProperties.slack()).toEpochMilli());
    }

    private Duration ttlOf(GameSession session) {
        return session.game().isOver() ? properties.finishedTtl() : properties.activeTtl();
    }
}
