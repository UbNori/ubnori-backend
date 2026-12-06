package com.ubnori.match;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 친선전 방 설정.
 *
 * @param ttl 방이 남아 있는 시간. 이 시간이 지나면 방과 초대 코드가 저절로 사라진다
 * @param codeLength 초대 코드 길이
 */
@ConfigurationProperties("ubnori.room")
public record RoomProperties(@DefaultValue("10m") Duration ttl, @DefaultValue("6") int codeLength) {

    static final int MIN_CODE_LENGTH = 4;
    static final int MAX_CODE_LENGTH = 16;

    public RoomProperties {
        if (ttl.toMillis() < 1000) {
            throw new IllegalArgumentException("ubnori.room.ttl은 1s 이상이어야 한다: " + ttl);
        }
        if (codeLength < MIN_CODE_LENGTH || codeLength > MAX_CODE_LENGTH) {
            throw new IllegalArgumentException(
                    "ubnori.room.code-length는 "
                            + MIN_CODE_LENGTH
                            + " 이상 "
                            + MAX_CODE_LENGTH
                            + " 이하여야 한다: "
                            + codeLength);
        }
    }
}
