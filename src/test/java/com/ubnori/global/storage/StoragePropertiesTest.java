package com.ubnori.global.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class StoragePropertiesTest {

    private static StorageProperties props(String accessKey, String secretKey) {
        return new StorageProperties(
                "bucket",
                "ap-northeast-2",
                null,
                accessKey,
                secretKey,
                Duration.ofMinutes(5),
                Duration.ofMinutes(5));
    }

    @Test
    void 키를_둘_다_주면_정적_자격_증명을_쓴다() {
        assertThat(props("a", "b").hasStaticCredentials()).isTrue();
    }

    @Test
    void 키가_없으면_AWS_기본_자격_증명을_쓴다() {
        assertThat(props(null, null).hasStaticCredentials()).isFalse();
        assertThat(props("", " ").hasStaticCredentials()).isFalse();
    }

    @Test
    void 키를_하나만_주면_서버를_띄울_수_없다() {
        assertThatThrownBy(() -> props("a", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> props(null, "b")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 주소를_지정할_수_있다() {
        StorageProperties properties =
                new StorageProperties(
                        "bucket",
                        "ap-northeast-2",
                        URI.create("http://localhost:9090"),
                        "a",
                        "b",
                        Duration.ofMinutes(5),
                        Duration.ofMinutes(5));

        assertThat(properties.endpoint()).hasHost("localhost").hasPort(9090);
    }
}
