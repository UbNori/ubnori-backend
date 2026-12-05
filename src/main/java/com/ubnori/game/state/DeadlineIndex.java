package com.ubnori.game.state;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 마감 색인({@code game:deadlines}): "언제 이 판을 다시 봐야 하는가"를 점수(epoch 밀리초) 순으로 모아 둔 Redis 정렬 집합.
 *
 * <p>색인은 <b>힌트</b>일 뿐 사실은 게임 상태에 있다. 검사기는 색인에서 지난 항목을 찾아 그 판을 잠그고 상태를 다시 읽어 확인한다. 항목의 종류는 둘이다.
 *
 * <ul>
 *   <li>{@code TURN:{gameId}} — 차례 마감(+허용 시간)이 지나면 서버가 대신 행동한다.
 *   <li>{@code ABSENT:{gameId}:{seat}} — 그 자리의 연결이 모두 끊긴 채 유예 시간이 지나면 기권패 처리한다.
 * </ul>
 *
 * <p>상태 저장과 함께 갱신해야 하는 항목은 {@link GameStateStore}가 같은 Redis 스크립트 안에서 쓴다. Redis Cluster에서는 이 키가 게임
 * 키와 다른 슬롯이라 그 스크립트가 동작하지 않으므로 Cluster는 지원하지 않는다.
 */
@Component
class DeadlineIndex {

    static final String KEY = "game:deadlines";

    private final StringRedisTemplate redis;

    DeadlineIndex(StringRedisTemplate redis) {
        this.redis = redis;
    }

    static String turnMember(String gameId) {
        return "TURN:" + gameId;
    }

    static String absentMember(String gameId, int seat) {
        return "ABSENT:" + gameId + ":" + seat;
    }

    void add(String member, Instant due) {
        redis.opsForZSet().add(KEY, member, due.toEpochMilli());
    }

    void remove(String member) {
        redis.opsForZSet().remove(KEY, member);
    }

    /** 항목의 마감. 없으면 비어 있다. */
    Optional<Instant> dueOf(String member) {
        Double score = redis.opsForZSet().score(KEY, member);
        return score == null
                ? Optional.empty()
                : Optional.of(Instant.ofEpochMilli(score.longValue()));
    }

    /** 마감이 {@code now} 이하인 항목을 마감이 이른 순서로 최대 {@code limit}개. */
    List<String> due(Instant now, int limit) {
        Set<String> members =
                redis.opsForZSet()
                        .rangeByScore(KEY, Double.NEGATIVE_INFINITY, now.toEpochMilli(), 0, limit);
        return members == null ? List.of() : List.copyOf(members);
    }

    /** 항목의 마감을 {@code due}로 바꾼다(없으면 올린다). */
    void postpone(String member, Instant due) {
        add(member, due);
    }
}
