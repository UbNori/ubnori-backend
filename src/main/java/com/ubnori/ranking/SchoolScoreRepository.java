package com.ubnori.ranking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@code university_score}와, 1인당 상한을 세려고 읽는 {@code game_player.school_counted}. */
@Repository
@RequiredArgsConstructor
class SchoolScoreRepository {

    private final JdbcTemplate jdbc;

    /** 학교 기록: 학교 하나의 한 기간. */
    record Row(long universityId, int wins, int losses) {

        int games() {
            return wins + losses;
        }
    }

    /** 그 회원의 판 가운데 학교 기록에 들어간 것의 수. 판이 끝난 시각이 {@code [from, to)}인 것만 센다. */
    int countCounted(long userId, LocalDateTime fromInclusive, LocalDateTime toExclusive) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM game_player gp JOIN game g ON g.id = gp.game_id"
                        + " WHERE gp.user_id = ? AND gp.school_counted"
                        + " AND g.ended_at >= ? AND g.ended_at < ?",
                Integer.class,
                userId,
                fromInclusive,
                toExclusive);
    }

    /** 한 문장으로 올린다(행이 없으면 만들고, 있으면 더한다). 동시에 불러도 서로의 증가를 잃지 않는다. */
    void add(long universityId, PeriodKind kind, LocalDate periodStart, int wins, int losses) {
        jdbc.update(
                "INSERT INTO university_score (university_id, period_kind, period_start, wins, losses)"
                        + " VALUES (?, ?, ?, ?, ?)"
                        + " ON DUPLICATE KEY UPDATE wins = wins + VALUES(wins),"
                        + " losses = losses + VALUES(losses)",
                universityId,
                kind.name(),
                periodStart,
                wins,
                losses);
    }

    /** 그 기간에 기록이 있는 모든 학교. */
    List<Row> findAll(PeriodKind kind, LocalDate periodStart) {
        return jdbc.query(
                "SELECT university_id, wins, losses FROM university_score"
                        + " WHERE period_kind = ? AND period_start = ?",
                (rs, i) -> new Row(rs.getLong(1), rs.getInt(2), rs.getInt(3)),
                kind.name(),
                periodStart);
    }
}
