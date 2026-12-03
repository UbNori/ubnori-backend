package com.ubnori.realtime;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * 웹소켓 설정. 잘못된 값이면 서버가 뜨지 않는다.
 *
 * @param connectTimeout 연결을 연 뒤 STOMP CONNECT 인증을 통과해야 하는 제한 시간. 넘기면 서버가 끊는다(인증 없는 연결이 자원을 잡고 있지
 *     못하게)
 * @param messageSizeLimit 클라이언트가 보내는 STOMP 메시지 하나의 크기 한도
 * @param heartbeat 서버와 클라이언트가 서로 살아 있음을 알리는 간격(끊김을 알아채는 데 쓴다)
 */
@Validated
@ConfigurationProperties("ubnori.websocket")
public record WebSocketProperties(
        @DefaultValue("10s") Duration connectTimeout,
        @DefaultValue("64KB") DataSize messageSizeLimit,
        @DefaultValue("10s") Duration heartbeat) {

    private static final Duration MIN_TIME = Duration.ofSeconds(1);
    private static final Duration MAX_TIME = Duration.ofMinutes(5);
    private static final DataSize MIN_SIZE = DataSize.ofKilobytes(1);
    private static final DataSize MAX_SIZE = DataSize.ofMegabytes(1);

    public WebSocketProperties {
        requireTime("connect-timeout", connectTimeout);
        requireTime("heartbeat", heartbeat);
        if (messageSizeLimit.compareTo(MIN_SIZE) < 0 || messageSizeLimit.compareTo(MAX_SIZE) > 0) {
            throw new IllegalArgumentException(
                    "ubnori.websocket.message-size-limit은 1KB 이상 1MB 이하여야 합니다: "
                            + messageSizeLimit);
        }
    }

    private static void requireTime(String name, Duration value) {
        if (value.compareTo(MIN_TIME) < 0 || value.compareTo(MAX_TIME) > 0) {
            throw new IllegalArgumentException(
                    "ubnori.websocket." + name + "은 1초 이상 5분 이하여야 합니다: " + value);
        }
    }
}
