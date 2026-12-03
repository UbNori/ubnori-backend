package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.game.engine.GameRuleException.Reason;
import org.junit.jupiter.api.Test;

class GameActionErrorCodeTest {

    @Test
    void 엔진의_모든_거절_사유가_같은_이름의_코드로_옮겨진다() {
        for (Reason reason : Reason.values()) {
            assertThat(GameActionErrorCode.of(reason).code())
                    .as("사유 %s", reason)
                    .isEqualTo(reason.name());
        }
    }

    @Test
    void 코드와_메시지는_모두_채워져_있다() {
        for (GameActionErrorCode code : GameActionErrorCode.values()) {
            assertThat(code.code()).isEqualTo(code.name());
            assertThat(code.message()).isNotBlank();
            assertThat(code.status()).isNotNull();
        }
    }
}
