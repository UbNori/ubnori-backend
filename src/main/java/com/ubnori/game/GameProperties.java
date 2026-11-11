package com.ubnori.game;

import com.ubnori.game.engine.ThrowOdds;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 게임 설정.
 *
 * @param flatProbability 윷가락 하나의 평평한 면이 나올 확률(0 초과 1 미만). 표준은 0.5이고, 올리면 윷·걸이 늘고 모가 줄어든다
 */
@Validated
@ConfigurationProperties("ubnori.game")
public record GameProperties(
        @DefaultValue("" + ThrowOdds.STANDARD_FLAT_PROBABILITY) double flatProbability) {

    public GameProperties {
        // 0이나 1이면 같은 결과만 나와 게임이 성립하지 않는다. 잘못된 값은 서버가 뜨지 않게 막는다.
        ThrowOdds.requireValid(flatProbability);
    }
}
