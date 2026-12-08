package com.ubnori.game.state;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class GameRecordPropertiesTest {

    private static final Duration OK = Duration.ofSeconds(1);

    @Test
    void 세_값은_모두_1ms_이상이어야_한다() {
        assertThatThrownBy(() -> new GameRecordProperties(Duration.ZERO, OK, OK))
                .hasMessageContaining("scan-interval");
        assertThatThrownBy(() -> new GameRecordProperties(OK, Duration.ZERO, OK))
                .hasMessageContaining("retry-delay");
        assertThatThrownBy(() -> new GameRecordProperties(OK, OK, Duration.ofNanos(1)))
                .hasMessageContaining("unsaved-ttl");
    }
}
