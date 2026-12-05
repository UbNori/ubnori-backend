package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class MatchPlannerTest {

    static final Instant NOW = Instant.parse("2026-12-05T00:10:00Z");
    static final MatchProperties P = MatchPropertiesTest.defaults();

    static Waiter w(long id, long school, int mmr, long waitedSeconds) {
        return new Waiter(id, school, mmr, NOW.minusSeconds(waitedSeconds));
    }

    static List<MatchPlanner.Pair> plan(MatchProperties p, Waiter... waiters) {
        return MatchPlanner.plan(List.of(waiters), NOW, p);
    }

    @Test
    void 범위_경계는_포함하고_넘으면_짝이_없다() {
        assertThat(plan(P, w(1, 1, 1000, 0), w(2, 2, 1100, 0))).hasSize(1);
        assertThat(plan(P, w(1, 1, 1000, 0), w(2, 2, 1101, 0))).isEmpty();
    }

    @Test
    void 같은_학교는_설정에_따라_짝이_안_되거나_된다() {
        assertThat(plan(P, w(1, 1, 1000, 0), w(2, 1, 1000, 0))).isEmpty();
        MatchProperties same =
                new MatchProperties(
                        100,
                        50,
                        Duration.ofSeconds(10),
                        500,
                        true,
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(1),
                        500);
        assertThat(plan(same, w(1, 1, 1000, 0), w(2, 1, 1000, 0))).hasSize(1);
    }

    @Test
    void 오래_기다린_사람의_범위가_적용된다() {
        // 1번은 20초 기다려 범위 200, 2번은 방금 와서 범위 100. 차이 150은 1번 범위에만 든다.
        List<MatchPlanner.Pair> pairs = plan(P, w(1, 1, 1000, 20), w(2, 2, 1150, 0));
        assertThat(pairs).hasSize(1);
        assertThat(pairs.get(0).first().userId()).isEqualTo(1);
        assertThat(pairs.get(0).second().userId()).isEqualTo(2);
    }

    @Test
    void 후보가_여럿이면_MMR이_가까운_사람_다음_오래_기다린_사람_다음_작은_번호() {
        List<MatchPlanner.Pair> nearest =
                plan(P, w(1, 1, 1000, 30), w(2, 2, 1050, 0), w(3, 3, 1010, 0));
        assertThat(nearest.get(0).second().userId()).isEqualTo(3);

        List<MatchPlanner.Pair> older =
                plan(P, w(1, 1, 1000, 30), w(2, 2, 1020, 5), w(3, 3, 980, 9));
        assertThat(older.get(0).second().userId()).isEqualTo(3);

        List<MatchPlanner.Pair> smaller =
                plan(P, w(1, 1, 1000, 30), w(5, 2, 1020, 5), w(4, 3, 980, 5));
        assertThat(smaller.get(0).second().userId()).isEqualTo(4);
    }

    @Test
    void 네_명이면_두_쌍이고_한_사람은_한_번만() {
        List<MatchPlanner.Pair> pairs =
                plan(P, w(1, 1, 1000, 40), w(2, 2, 1010, 30), w(3, 3, 1020, 20), w(4, 4, 1030, 10));
        assertThat(pairs).hasSize(2);
        List<Long> ids = new ArrayList<>();
        pairs.forEach(
                p -> {
                    ids.add(p.first().userId());
                    ids.add(p.second().userId());
                });
        assertThat(ids).doesNotHaveDuplicates().hasSize(4);
    }

    @Test
    void 홀수면_한_명이_남는다() {
        assertThat(plan(P, w(1, 1, 1000, 0), w(2, 2, 1000, 0), w(3, 3, 1000, 0))).hasSize(1);
    }

    @Test
    void 빈_줄과_한_명은_빈_목록() {
        assertThat(MatchPlanner.plan(List.of(), NOW, P)).isEmpty();
        assertThat(plan(P, w(1, 1, 1000, 0))).isEmpty();
    }

    @Test
    void 모두_같은_학교면_빈_목록() {
        assertThat(plan(P, w(1, 1, 1000, 0), w(2, 1, 1000, 0), w(3, 1, 1000, 0))).isEmpty();
    }

    @Test
    void 입력_순서가_달라도_결과가_같다() {
        List<Waiter> in =
                new ArrayList<>(
                        List.of(
                                w(1, 1, 1000, 40),
                                w(2, 2, 1010, 30),
                                w(3, 3, 1020, 20),
                                w(4, 4, 1030, 10),
                                w(5, 5, 2000, 5)));
        List<MatchPlanner.Pair> expected = MatchPlanner.plan(in, NOW, P);
        for (int i = 0; i < 10; i++) {
            Collections.shuffle(in);
            assertThat(MatchPlanner.plan(in, NOW, P)).isEqualTo(expected);
        }
    }
}
