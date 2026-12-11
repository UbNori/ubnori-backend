package com.ubnori.ranking;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;

/** 학교 점수의 기간. 주와 시즌(분기)의 경계를 서울 시각으로 계산한다. */
public final class Periods {

    private static final int MONTHS_PER_QUARTER = 3;

    private Periods() {}

    /** 그 시각이 속한 주의 월요일 날짜. 주는 월요일 00:00에 시작한다. */
    public static LocalDate weekStart(LocalDateTime seoulTime) {
        return seoulTime.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** 그 시각이 속한 분기. */
    public static Quarter quarterOf(LocalDateTime seoulTime) {
        int month = seoulTime.getMonthValue();
        int firstMonth = (month - 1) / MONTHS_PER_QUARTER * MONTHS_PER_QUARTER + 1;
        LocalDateTime startsAt = LocalDate.of(seoulTime.getYear(), firstMonth, 1).atStartOfDay();
        String name = seoulTime.getYear() + "-Q" + ((firstMonth - 1) / MONTHS_PER_QUARTER + 1);
        return new Quarter(name, startsAt, startsAt.plusMonths(MONTHS_PER_QUARTER));
    }

    /**
     * @param name 예 {@code 2026-Q4}
     * @param endsAt 다음 분기의 시작. 이 시각은 포함하지 않는다
     */
    public record Quarter(String name, LocalDateTime startsAt, LocalDateTime endsAt) {}
}
