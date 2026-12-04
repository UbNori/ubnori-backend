package com.ubnori.game.state;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 한 번의 던지기·이동에 주는 시간과 시간 초과 규칙.
 *
 * @param limit 던지기·이동 한 번의 제한 시간. 행동이 반영될 때마다 새로 센다
 * @param slack 마감이 지난 뒤 서버가 대신 행동하기까지 더 기다리는 시간(마감 직전에 보낸 요청이 늦게 도착하는 것을 봐준다)
 * @param maxTimeouts 같은 사람이 연달아 시간 초과할 수 있는 횟수. 이 횟수째 시간 초과면 기권패다(1 이상)
 */
@ConfigurationProperties("ubnori.game.turn")
public record GameTurnProperties(
        @DefaultValue("20s") Duration limit,
        @DefaultValue("1s") Duration slack,
        @DefaultValue("3") int maxTimeouts) {

    public GameTurnProperties {
        if (limit.toMillis() < 1) {
            throw new IllegalArgumentException("ubnori.game.turn.limit은 1ms 이상이어야 한다: " + limit);
        }
        if (slack.isNegative()) {
            throw new IllegalArgumentException("ubnori.game.turn.slack은 0 이상이어야 한다: " + slack);
        }
        if (maxTimeouts < 1) {
            throw new IllegalArgumentException(
                    "ubnori.game.turn.max-timeouts는 1 이상이어야 한다: " + maxTimeouts);
        }
    }
}
