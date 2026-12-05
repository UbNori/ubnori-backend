package com.ubnori.match;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 줄에 선 사람들에게서 짝을 정한다. 순수 계산이라 Redis도 시계도 모른다.
 *
 * <p>오래 기다린 사람부터 차례로 상대를 찾는다. 상대는 아직 짝이 없는 다른 사람 중 MMR 차이가 차례를 맡은 사람의 허용 범위 안이고(같은 학교 제외는 설정에 따른다),
 * 여럿이면 MMR이 가까운 사람, 같으면 오래 기다린 사람, 그래도 같으면 회원 번호가 작은 사람이다. 한 계획에서 사람은 한 번만 짝이 된다.
 */
final class MatchPlanner {

    private static final Comparator<Waiter> OLDEST_FIRST =
            Comparator.comparing(Waiter::since).thenComparingLong(Waiter::userId);

    private MatchPlanner() {}

    /**
     * @param first 먼저 차례를 맡은(더 오래 기다린) 사람
     */
    record Pair(Waiter first, Waiter second) {}

    static List<Pair> plan(List<Waiter> waiters, Instant now, MatchProperties properties) {
        List<Waiter> ordered = new ArrayList<>(waiters);
        ordered.sort(OLDEST_FIRST);

        Set<Long> taken = new HashSet<>();
        List<Pair> pairs = new ArrayList<>();
        for (Waiter turn : ordered) {
            if (taken.contains(turn.userId())) {
                continue;
            }
            int range = properties.rangeFor(Duration.between(turn.since(), now));
            Waiter best = null;
            for (Waiter candidate : ordered) {
                if (candidate.userId() == turn.userId() || taken.contains(candidate.userId())) {
                    continue;
                }
                if (!properties.allowSameSchool()
                        && candidate.universityId() == turn.universityId()) {
                    continue;
                }
                if (Math.abs((long) candidate.mmr() - turn.mmr()) > range) {
                    continue;
                }
                if (best == null || closer(turn, candidate, best)) {
                    best = candidate;
                }
            }
            if (best != null) {
                taken.add(turn.userId());
                taken.add(best.userId());
                pairs.add(new Pair(turn, best));
            }
        }
        return pairs;
    }

    /** candidate가 best보다 turn에게 더 알맞은가(ordered는 이미 오래 기다린 순이라 같으면 앞선 쪽을 유지한다). */
    private static boolean closer(Waiter turn, Waiter candidate, Waiter best) {
        long dc = Math.abs((long) candidate.mmr() - turn.mmr());
        long db = Math.abs((long) best.mmr() - turn.mmr());
        return dc < db;
    }
}
