package com.ubnori.ranking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 판이 저장될 때 학교의 승·패를 주간·시즌으로 쌓는다. 판을 저장하는 트랜잭션 안에서, 두 회원을 잠근 뒤에 부른다(1인당 상한을 세는 동안 같은 회원의 다른 판이 끼어들지
 * 못한다).
 */
@Component
@RequiredArgsConstructor
public class SchoolScoreBook {

    private final SchoolScoreRepository scores;
    private final Seasons seasons;
    private final SchoolScoreProperties properties;

    /**
     * 판에 낀 사람마다 따로 정해 학교 기록에 넣는다. 들어가려면 점수에 넣은 판이고, 학교가 있고, 판이 끝난 주와 시즌 모두에서 그 회원의 반영 판 수가 상한 미만이어야
     * 한다. 한쪽만 들어갈 수도 있다.
     *
     * @param endedAt 판이 끝난 서울 시각
     * @return {@code sides}와 같은 순서로, 그 사람의 판을 학교 기록에 넣었는지
     */
    public List<Boolean> record(LocalDateTime endedAt, List<Side> sides) {
        if (sides.stream().noneMatch(Side::eligible)) {
            // 시즌도 만들지 않는다. 친선전 같은 판은 학교 기록과 상관없다.
            return sides.stream().map(side -> false).toList();
        }
        Season season = seasons.at(endedAt);
        LocalDate seasonStart = season.getStartsAt().toLocalDate();
        LocalDateTime weekFrom = Periods.weekStart(endedAt).atStartOfDay();
        LocalDateTime weekTo = weekFrom.plusDays(7);

        List<Boolean> counted = new ArrayList<>();
        // 학교 번호·기간 종류 순서로 모아서 올린다. 모든 저장이 같은 순서로 행을 잡아 서로 엇갈리지 않는다.
        Map<Key, int[]> increments = new TreeMap<>();
        for (Side side : sides) {
            boolean under =
                    side.eligible()
                            && scores.countCounted(side.userId(), weekFrom, weekTo)
                                    < properties.cap(PeriodKind.WEEK)
                            && scores.countCounted(
                                            side.userId(), season.getStartsAt(), season.getEndsAt())
                                    < properties.cap(PeriodKind.SEASON);
            counted.add(under);
            if (under) {
                increase(increments, side, PeriodKind.WEEK, weekFrom.toLocalDate());
                increase(increments, side, PeriodKind.SEASON, seasonStart);
            }
        }
        increments.forEach(
                (key, wl) ->
                        scores.add(
                                key.universityId(), key.kind(), key.periodStart(), wl[0], wl[1]));
        return counted;
    }

    private static void increase(
            Map<Key, int[]> increments, Side side, PeriodKind kind, LocalDate periodStart) {
        int[] wl =
                increments.computeIfAbsent(
                        new Key(side.universityId(), kind, periodStart), key -> new int[2]);
        wl[side.won() ? 0 : 1] += 1;
    }

    /**
     * @param universityId 판을 둘 때의 학교. 없으면 null
     * @param won 이긴 쪽인지
     * @param rated 이 판이 점수(MMR)에 들어갔는지
     */
    public record Side(long userId, Long universityId, boolean won, boolean rated) {

        boolean eligible() {
            return rated && universityId != null;
        }
    }

    private record Key(long universityId, PeriodKind kind, LocalDate periodStart)
            implements Comparable<Key> {

        @Override
        public int compareTo(Key other) {
            int byUniversity = Long.compare(universityId, other.universityId);
            return byUniversity != 0 ? byUniversity : kind.compareTo(other.kind);
        }
    }
}
