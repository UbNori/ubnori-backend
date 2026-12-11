package com.ubnori.ranking;

import com.ubnori.game.record.dto.GameSchool;
import com.ubnori.global.time.Times;
import com.ubnori.ranking.dto.UniversityRankingResponse;
import com.ubnori.ranking.dto.UniversityRankingResponse.Entry;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 학교 랭킹. 조회만 하고 주·시즌 행을 만들지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SchoolRankingService {

    private static final int WINRATE_DIGITS = 4;

    private final SchoolScoreRepository scores;
    private final Seasons seasons;
    private final SchoolScoreProperties properties;
    private final UniversityRepository universities;
    private final UserRepository users;

    public UniversityRankingResponse universities(long userId, PeriodKind kind) {
        LocalDateTime now = Times.now();
        Window window = window(kind, now);
        int minGames = properties.minGames(kind);

        List<SchoolScoreRepository.Row> rows =
                window.rowsStart() == null
                        ? List.of()
                        : scores.findAll(kind, window.rowsStart()).stream()
                                .filter(row -> row.games() > 0)
                                .toList();
        List<Entry> ranking = rank(rows, minGames);

        User me = users.findById(userId).orElseThrow();
        Long myUniversityId = me.getUniversity() == null ? null : me.getUniversity().getId();
        Entry mine =
                myUniversityId == null
                        ? null
                        : ranking.stream()
                                .filter(entry -> entry.university().id().equals(myUniversityId))
                                .findFirst()
                                .orElse(null);
        return new UniversityRankingResponse(
                new UniversityRankingResponse.Period(
                        kind,
                        Times.toInstant(window.start()),
                        Times.toInstant(window.end()),
                        minGames),
                ranking,
                mine);
    }

    /**
     * @param rowsStart 기록의 {@code period_start}. 시즌 행이 아직 없으면 기록도 없어 null
     */
    private record Window(LocalDateTime start, LocalDateTime end, LocalDate rowsStart) {}

    private Window window(PeriodKind kind, LocalDateTime now) {
        if (kind == PeriodKind.WEEK) {
            LocalDateTime start = Periods.weekStart(now).atStartOfDay();
            return new Window(start, start.plusDays(7), start.toLocalDate());
        }
        Optional<Season> season = seasons.find(now);
        if (season.isPresent()) {
            Season current = season.get();
            return new Window(
                    current.getStartsAt(),
                    current.getEndsAt(),
                    current.getStartsAt().toLocalDate());
        }
        Periods.Quarter quarter = Periods.quarterOf(now);
        return new Window(quarter.startsAt(), quarter.endsAt(), null);
    }

    /** 자격 있는 학교를 승률·판 수 순으로 먼저, 자격 미달을 같은 순서로 뒤에 둔다. */
    private List<Entry> rank(List<SchoolScoreRepository.Row> rows, int minGames) {
        Map<Long, University> schools =
                universities
                        .findAllById(
                                rows.stream().map(SchoolScoreRepository.Row::universityId).toList())
                        .stream()
                        .collect(Collectors.toMap(University::getId, Function.identity()));
        // 승률은 정수끼리 비교한다(부동소수점 반올림으로 순서가 바뀌지 않게): a가 위면 a.승 × b.판 > b.승 × a.판.
        Comparator<SchoolScoreRepository.Row> order =
                ((Comparator<SchoolScoreRepository.Row>)
                                (x, y) ->
                                        Long.compare(
                                                (long) y.wins() * x.games(),
                                                (long) x.wins() * y.games()))
                        .thenComparing(
                                Comparator.comparingInt(SchoolScoreRepository.Row::games)
                                        .reversed())
                        .thenComparingLong(SchoolScoreRepository.Row::universityId);
        List<SchoolScoreRepository.Row> qualified =
                rows.stream().filter(row -> row.games() >= minGames).sorted(order).toList();
        List<SchoolScoreRepository.Row> others =
                rows.stream().filter(row -> row.games() < minGames).sorted(order).toList();

        List<Entry> entries = new ArrayList<>();
        int rank = 0;
        SchoolScoreRepository.Row previous = null;
        for (int i = 0; i < qualified.size(); i += 1) {
            SchoolScoreRepository.Row row = qualified.get(i);
            if (previous == null || !sameStanding(previous, row)) {
                rank = i + 1;
            }
            entries.add(entry(rank, row, schools));
            previous = row;
        }
        for (SchoolScoreRepository.Row row : others) {
            entries.add(entry(null, row, schools));
        }
        return entries;
    }

    private static boolean sameStanding(SchoolScoreRepository.Row a, SchoolScoreRepository.Row b) {
        return a.games() == b.games() && a.wins() == b.wins();
    }

    private static Entry entry(
            Integer rank, SchoolScoreRepository.Row row, Map<Long, University> schools) {
        int games = row.games();
        double winRate =
                BigDecimal.valueOf(row.wins())
                        .divide(BigDecimal.valueOf(games), WINRATE_DIGITS, RoundingMode.HALF_UP)
                        .doubleValue();
        return new Entry(
                rank,
                GameSchool.from(schools.get(row.universityId())),
                row.wins(),
                row.losses(),
                games,
                winRate);
    }
}
