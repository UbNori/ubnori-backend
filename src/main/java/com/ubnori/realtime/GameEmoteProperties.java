package com.ubnori.realtime;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 이모티콘 설정.
 *
 * @param cooldown 같은 판에서 같은 회원이 이모티콘을 다시 보내기까지 기다려야 하는 시간. 상대 화면을 이모티콘으로 도배하지 못하게 하는 장치다
 */
@ConfigurationProperties("ubnori.game.emote")
public record GameEmoteProperties(@DefaultValue("2s") Duration cooldown) {

    public GameEmoteProperties {
        // Redis의 만료 시간은 1ms 이상이어야 한다. 잘못된 값은 서버가 뜨지 않게 막는다.
        if (cooldown.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "ubnori.game.emote.cooldown은 1ms 이상이어야 한다: " + cooldown);
        }
    }
}
