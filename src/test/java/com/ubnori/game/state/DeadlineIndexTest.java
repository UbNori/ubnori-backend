package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 마감 색인을 실제 Redis로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DeadlineIndexTest {

    private static final Instant BASE = Instant.parse("2200-01-01T00:00:00Z");

    @Autowired DeadlineIndex index;
    @Autowired StringRedisTemplate redis;

    private final String id = UUID.randomUUID().toString();

    /** 다른 테스트가 만든 항목(실제 시각의 점수)이 "지난 항목"에 섞이지 않도록 색인을 비우고 시작한다. 테스트는 한 번에 하나씩 돈다. */
    @BeforeEach
    @AfterEach
    void clearIndex() {
        redis.delete(DeadlineIndex.KEY);
    }

    @Test
    void 멤버_이름은_종류와_게임과_자리를_담는다() {
        assertThat(DeadlineIndex.turnMember(id)).isEqualTo("TURN:" + id);
        assertThat(DeadlineIndex.absentMember(id, 1)).isEqualTo("ABSENT:" + id + ":1");
    }

    @Test
    void 지난_항목만_점수_순으로_돌려준다() {
        index.add(DeadlineIndex.turnMember(id), BASE.plusSeconds(30));
        index.add(DeadlineIndex.absentMember(id, 0), BASE.plusSeconds(10));
        index.add(DeadlineIndex.absentMember(id, 1), BASE.plusSeconds(20));

        assertThat(index.due(BASE.plusSeconds(25), 10))
                .containsExactly(
                        DeadlineIndex.absentMember(id, 0), DeadlineIndex.absentMember(id, 1));
        assertThat(index.due(BASE.plusSeconds(5), 10)).isEmpty();
        assertThat(index.due(BASE.plusSeconds(30), 10)).hasSize(3).last().isEqualTo("TURN:" + id);
    }

    @Test
    void 한_번에_돌려주는_수에_상한이_있다() {
        index.add(DeadlineIndex.absentMember(id, 0), BASE.plusSeconds(10));
        index.add(DeadlineIndex.absentMember(id, 1), BASE.plusSeconds(20));

        assertThat(index.due(BASE.plusSeconds(60), 1))
                .containsExactly(DeadlineIndex.absentMember(id, 0));
    }

    @Test
    void 제거하면_더는_나오지_않는다() {
        index.add(DeadlineIndex.turnMember(id), BASE.plusSeconds(10));

        index.remove(DeadlineIndex.turnMember(id));

        assertThat(index.due(BASE.plusSeconds(60), 10)).isEmpty();
    }

    @Test
    void 미루면_점수가_바뀌어_그때까지_나오지_않는다() {
        index.add(DeadlineIndex.turnMember(id), BASE.plusSeconds(10));

        index.postpone(DeadlineIndex.turnMember(id), BASE.plusSeconds(100));

        assertThat(index.due(BASE.plusSeconds(60), 10)).isEmpty();
        assertThat(index.due(BASE.plusSeconds(100), 10)).isEqualTo(List.of("TURN:" + id));
        assertThat(redis.opsForZSet().score(DeadlineIndex.KEY, "TURN:" + id))
                .isEqualTo((double) BASE.plusSeconds(100).toEpochMilli());
    }
}
