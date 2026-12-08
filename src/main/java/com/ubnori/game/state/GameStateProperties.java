package com.ubnori.game.state;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 진행 중 게임 상태의 보관·잠금 설정.
 *
 * @param activeTtl 진행 중인 게임을 마지막 행동 뒤 얼마나 보관하는지. 행동할 때마다 다시 센다. 버려진 게임이 Redis에 영원히 남지 않게 하는 안전장치라
 *     넉넉하게 둔다
 * @param finishedTtl 끝난 게임을 DB에 저장한 뒤 얼마나 더 보관하는지. 그 사이에 재접속한 사람이 결과를 볼 수 있다. 저장 전까지는 {@link
 *     GameRecordProperties#unsavedTtl()}만큼 둔다
 * @param lockTtl 잠금의 최대 유지 시간. 서버가 잠금을 쥔 채 죽어도 이 시간이 지나면 풀린다
 * @param lockWait 다른 요청이 처리 중일 때 잠금을 기다리는 최대 시간
 */
@ConfigurationProperties("ubnori.game.state")
public record GameStateProperties(
        @DefaultValue("6h") Duration activeTtl,
        @DefaultValue("10m") Duration finishedTtl,
        @DefaultValue("5s") Duration lockTtl,
        @DefaultValue("1s") Duration lockWait) {

    public GameStateProperties {
        // Redis의 만료 시간은 1ms 이상이어야 한다. 잘못된 값은 서버가 뜨지 않게 막는다.
        requireAtLeastOneMillisecond("active-ttl", activeTtl);
        requireAtLeastOneMillisecond("finished-ttl", finishedTtl);
        requireAtLeastOneMillisecond("lock-ttl", lockTtl);
        if (lockWait.isNegative()) {
            throw new IllegalArgumentException(
                    "ubnori.game.state.lock-wait는 0 이상이어야 한다: " + lockWait);
        }
    }

    private static void requireAtLeastOneMillisecond(String name, Duration value) {
        if (value.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "ubnori.game.state." + name + "은(는) 1ms 이상이어야 한다: " + value);
        }
    }
}
