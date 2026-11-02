package com.ubnori.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CorsPropertiesTest {

    @Test
    void 올바른_출처는_그대로_받는다() {
        var properties =
                new CorsProperties(
                        List.of(
                                "http://localhost:5173",
                                "https://app.example.com",
                                "https://dev-app.example.co.kr:8443"));

        assertThat(properties.allowedOrigins())
                .containsExactly(
                        "http://localhost:5173",
                        "https://app.example.com",
                        "https://dev-app.example.co.kr:8443");
    }

    @Test
    void 앞뒤_공백과_빈_값은_정리한다() {
        var properties = new CorsProperties(Arrays.asList("  https://app.example.com ", "", "   "));

        assertThat(properties.allowedOrigins()).containsExactly("https://app.example.com");
    }

    @Test
    void 비어_있거나_없으면_허용하는_출처가_없는_것이다() {
        assertThat(new CorsProperties(List.of()).allowedOrigins()).isEmpty();
        assertThat(new CorsProperties(null).allowedOrigins()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "*",
                "https://*.example.com",
                "https://app.example.com/",
                "https://app.example.com/path",
                "app.example.com",
                "ftp://app.example.com",
                "null",
                "https://app.example.com:99999999",
                "https://app example.com"
            })
    void 와일드카드나_형식이_틀린_출처는_서버_시작_단계에서_거부한다(String origin) {
        assertThatThrownBy(() -> new CorsProperties(List.of("https://ok.example.com", origin)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CORS_ALLOWED_ORIGINS");
    }
}
