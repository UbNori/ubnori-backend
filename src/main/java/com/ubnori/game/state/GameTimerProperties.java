package com.ubnori.game.state;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 마감 검사기 설정.
 *
 * @param scanInterval 마감 색인을 훑는 주기
 */
@ConfigurationProperties("ubnori.game.timer")
public record GameTimerProperties(@DefaultValue("500ms") Duration scanInterval) {

    public GameTimerProperties {
        if (scanInterval.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "ubnori.game.timer.scan-interval은 1ms 이상이어야 한다: " + scanInterval);
        }
    }
}
