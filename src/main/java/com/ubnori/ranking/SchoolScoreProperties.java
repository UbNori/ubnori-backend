package com.ubnori.ranking;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 학교 점수 설정.
 *
 * @param weekCap 회원 한 명이 한 주에 학교 기록에 넣을 수 있는 판 수
 * @param seasonCap 회원 한 명이 한 시즌에 학교 기록에 넣을 수 있는 판 수
 * @param weekMinGames 학교가 주간 순위에 오르는 데 필요한 반영 판 수
 * @param seasonMinGames 학교가 시즌 순위에 오르는 데 필요한 반영 판 수
 */
@ConfigurationProperties("ubnori.ranking.school")
public record SchoolScoreProperties(
        @DefaultValue("20") int weekCap,
        @DefaultValue("100") int seasonCap,
        @DefaultValue("20") int weekMinGames,
        @DefaultValue("50") int seasonMinGames) {

    public SchoolScoreProperties {
        requirePositive("week-cap", weekCap);
        requirePositive("season-cap", seasonCap);
        requirePositive("week-min-games", weekMinGames);
        requirePositive("season-min-games", seasonMinGames);
    }

    public int cap(PeriodKind kind) {
        return kind == PeriodKind.WEEK ? weekCap : seasonCap;
    }

    public int minGames(PeriodKind kind) {
        return kind == PeriodKind.WEEK ? weekMinGames : seasonMinGames;
    }

    private static void requirePositive(String name, int value) {
        if (value < 1) {
            throw new IllegalArgumentException(
                    "ubnori.ranking.school." + name + "은 1 이상이어야 한다: " + value);
        }
    }
}
