package com.ubnori.ranking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PeriodsTest {

    @Test
    void 주는_월요일_영시에_시작한다() {
        assertThat(Periods.weekStart(LocalDateTime.parse("2026-12-13T23:59:59.999")))
                .isEqualTo(LocalDate.parse("2026-12-07"));
        assertThat(Periods.weekStart(LocalDateTime.parse("2026-12-14T00:00:00")))
                .isEqualTo(LocalDate.parse("2026-12-14"));
        assertThat(Periods.weekStart(LocalDateTime.parse("2026-12-08T10:00:00")))
                .isEqualTo(LocalDate.parse("2026-12-07"));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-01-01T00:00:00, 2026-Q1, 2026-01-01T00:00:00, 2026-04-01T00:00:00",
        "2026-03-31T23:59:59, 2026-Q1, 2026-01-01T00:00:00, 2026-04-01T00:00:00",
        "2026-04-01T00:00:00, 2026-Q2, 2026-04-01T00:00:00, 2026-07-01T00:00:00",
        "2026-12-31T23:59:59, 2026-Q4, 2026-10-01T00:00:00, 2027-01-01T00:00:00",
        "2027-01-01T00:00:00, 2027-Q1, 2027-01-01T00:00:00, 2027-04-01T00:00:00"
    })
    void 분기는_석_달이고_끝은_미포함이다(String at, String name, String start, String end) {
        Periods.Quarter quarter = Periods.quarterOf(LocalDateTime.parse(at));

        assertThat(quarter)
                .isEqualTo(
                        new Periods.Quarter(
                                name, LocalDateTime.parse(start), LocalDateTime.parse(end)));
    }
}
