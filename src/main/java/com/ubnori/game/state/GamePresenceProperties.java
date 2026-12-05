package com.ubnori.game.state;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 판 접속(그 판의 토픽을 구독한 연결) 추적 설정.
 *
 * @param grace 판에 접속한 사람이 아무도 없게 된 뒤 기권패 처리까지 기다리는 시간
 * @param ttl 연결 기록의 유효 시간. 서버가 죽어 정리하지 못한 기록이 이 시간이 지나면 사라진다
 * @param refresh 서버가 자기 연결 기록의 유효 시간을 늘리는 주기. {@code ttl}보다 짧아야 한다
 */
@ConfigurationProperties("ubnori.game.presence")
public record GamePresenceProperties(
        @DefaultValue("60s") Duration grace,
        @DefaultValue("60s") Duration ttl,
        @DefaultValue("20s") Duration refresh) {

    public GamePresenceProperties {
        requirePositive("grace", grace);
        requirePositive("ttl", ttl);
        requirePositive("refresh", refresh);
    }

    private static void requirePositive(String name, Duration value) {
        if (value.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "ubnori.game.presence." + name + "은(는) 1ms 이상이어야 한다: " + value);
        }
    }
}
