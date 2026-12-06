package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RoomPropertiesTest {

    @Test
    void 기본값은_10분과_여섯_자리다() {
        RoomProperties defaults = new RoomProperties(Duration.ofMinutes(10), 6);

        assertThat(defaults.ttl()).isEqualTo(Duration.ofMinutes(10));
        assertThat(defaults.codeLength()).isEqualTo(6);
    }

    @Test
    void 유효_시간이_1초_미만이면_서버가_뜨지_않는다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RoomProperties(Duration.ofMillis(999), 6))
                .withMessageContaining("ubnori.room.ttl");
        assertThatCode(() -> new RoomProperties(Duration.ofSeconds(1), 6))
                .doesNotThrowAnyException();
    }

    @Test
    void 코드_길이는_4에서_16_사이여야_한다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RoomProperties(Duration.ofMinutes(10), 3))
                .withMessageContaining("ubnori.room.code-length");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RoomProperties(Duration.ofMinutes(10), 17))
                .withMessageContaining("ubnori.room.code-length");
        assertThatCode(() -> new RoomProperties(Duration.ofMinutes(10), 4))
                .doesNotThrowAnyException();
        assertThatCode(() -> new RoomProperties(Duration.ofMinutes(10), 16))
                .doesNotThrowAnyException();
    }
}
