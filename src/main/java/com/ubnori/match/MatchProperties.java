package com.ubnori.match;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 빠른 대전 매칭 설정.
 *
 * @param initialRange 줄에 서자마자 허용하는 MMR 차이
 * @param rangeStep 한 단계마다 넓어지는 MMR 차이
 * @param rangeStepInterval 한 단계가 지나는 데 걸리는 기다림
 * @param maxRange 허용 MMR 차이의 상한
 * @param allowSameSchool 같은 학교끼리도 짝을 지어 주는지
 * @param queueTtl 줄 항목의 유효 시간. 갱신이 끊기면 이 시간 뒤 사라진다
 * @param refresh 연결을 들고 있는 서버가 줄 항목을 늘리는 주기(queueTtl보다 짧아야 한다)
 * @param scanInterval 줄을 훑어 짝을 짓는 주기
 * @param scanLimit 한 번에 읽는 최대 인원(2 이상)
 */
@ConfigurationProperties("ubnori.match")
public record MatchProperties(
        @DefaultValue("100") int initialRange,
        @DefaultValue("50") int rangeStep,
        @DefaultValue("10s") Duration rangeStepInterval,
        @DefaultValue("500") int maxRange,
        @DefaultValue("false") boolean allowSameSchool,
        @DefaultValue("30s") Duration queueTtl,
        @DefaultValue("10s") Duration refresh,
        @DefaultValue("1s") Duration scanInterval,
        @DefaultValue("500") int scanLimit) {

    public MatchProperties {
        if (initialRange < 0) {
            throw new IllegalArgumentException(
                    "ubnori.match.initial-range는 0 이상이어야 한다: " + initialRange);
        }
        if (rangeStep < 0) {
            throw new IllegalArgumentException("ubnori.match.range-step은 0 이상이어야 한다: " + rangeStep);
        }
        if (rangeStepInterval.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "ubnori.match.range-step-interval은 1ms 이상이어야 한다: " + rangeStepInterval);
        }
        if (maxRange < initialRange) {
            throw new IllegalArgumentException(
                    "ubnori.match.max-range는 initial-range 이상이어야 한다: " + maxRange);
        }
        if (queueTtl.toMillis() < 1000) {
            throw new IllegalArgumentException("ubnori.match.queue-ttl은 1s 이상이어야 한다: " + queueTtl);
        }
        if (refresh.toMillis() < 1) {
            throw new IllegalArgumentException("ubnori.match.refresh는 1ms 이상이어야 한다: " + refresh);
        }
        if (refresh.compareTo(queueTtl) >= 0) {
            throw new IllegalArgumentException(
                    "ubnori.match.refresh는 queue-ttl보다 짧아야 한다: " + refresh + " >= " + queueTtl);
        }
        if (scanInterval.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "ubnori.match.scan-interval은 1ms 이상이어야 한다: " + scanInterval);
        }
        if (scanLimit < 2) {
            throw new IllegalArgumentException("ubnori.match.scan-limit은 2 이상이어야 한다: " + scanLimit);
        }
    }

    /** 이만큼 기다린 사람이 허용하는 MMR 차이. 음수 시간은 0으로 본다. */
    public int rangeFor(Duration waited) {
        long steps = waited.isNegative() ? 0 : waited.toMillis() / rangeStepInterval.toMillis();
        long range = initialRange + steps * (long) rangeStep;
        return (int) Math.min(maxRange, range);
    }
}
