package com.ubnori.global.time;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * DB와 엔티티의 시각(LocalDateTime)은 서울 시각이다(jdbc.time_zone=Asia/Seoul). API로 내릴 때는 시간대를 담은 UTC {@link
 * Instant}로 바꿔 클라이언트가 어디서든 같은 순간으로 읽게 한다.
 */
public final class Times {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private Times() {}

    /** null이면 null. */
    public static Instant toInstant(LocalDateTime seoulTime) {
        return seoulTime == null ? null : seoulTime.atZone(SEOUL).toInstant();
    }
}
