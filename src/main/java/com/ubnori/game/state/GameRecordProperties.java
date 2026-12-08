package com.ubnori.game.state;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 끝난 판을 DB에 남기는 설정.
 *
 * @param scanInterval 저장 대기 목록을 훑는 간격
 * @param retryDelay 저장에 실패한 판을 다시 시도하기까지의 시간
 * @param unsavedTtl 저장하지 못한 판을 Redis에 두는 최대 시간. 이보다 오래 DB가 죽어 있으면 그 판의 기록은 사라진다
 */
@ConfigurationProperties("ubnori.game.record")
public record GameRecordProperties(
        @DefaultValue("500ms") Duration scanInterval,
        @DefaultValue("5s") Duration retryDelay,
        @DefaultValue("7d") Duration unsavedTtl) {

    public GameRecordProperties {
        requireAtLeastOneMillisecond("scan-interval", scanInterval);
        requireAtLeastOneMillisecond("retry-delay", retryDelay);
        requireAtLeastOneMillisecond("unsaved-ttl", unsavedTtl);
    }

    private static void requireAtLeastOneMillisecond(String name, Duration value) {
        if (value.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "ubnori.game.record." + name + "은(는) 1ms 이상이어야 한다: " + value);
        }
    }
}
