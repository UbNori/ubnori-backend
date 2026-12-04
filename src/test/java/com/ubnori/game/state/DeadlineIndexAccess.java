package com.ubnori.game.state;

import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 다른 패키지의 테스트가 마감 색인을 들여다보고 비우게 해 주는 도우미. 색인이 이 패키지 전용이라 같은 패키지에 둔다. */
@TestComponent
public class DeadlineIndexAccess {

    private final DeadlineIndex index;
    private final StringRedisTemplate redis;

    @Autowired
    DeadlineIndexAccess(DeadlineIndex index, StringRedisTemplate redis) {
        this.index = index;
        this.redis = redis;
    }

    public Optional<Instant> dueOf(String member) {
        return index.dueOf(member);
    }

    public void clear() {
        redis.delete(DeadlineIndex.KEY);
    }
}
