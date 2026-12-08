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

    /**
     * 지금의 서울 시각. DB에 저장하는 시각(LocalDateTime)은 서버 JVM의 시간대와 상관없이 항상 이 기준으로 만든다. {@code
     * LocalDateTime.now()}를 그대로 쓰면 JVM이 UTC로 도는 서버에서 9시간 어긋난 값이 저장된다.
     */
    public static LocalDateTime now() {
        return LocalDateTime.now(SEOUL);
    }

    /** 어느 순간의 서울 시각(DB에 저장하는 형태). */
    public static LocalDateTime toSeoul(Instant instant) {
        return LocalDateTime.ofInstant(instant, SEOUL);
    }

    /** null이면 null. */
    public static Instant toInstant(LocalDateTime seoulTime) {
        return seoulTime == null ? null : seoulTime.atZone(SEOUL).toInstant();
    }
}
