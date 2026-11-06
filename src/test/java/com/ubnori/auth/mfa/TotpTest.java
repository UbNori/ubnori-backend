package com.ubnori.auth.mfa;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** RFC 6238(TOTP)과 RFC 4648(Base32)의 표준 시험값으로 검증한다. 인증 앱과 호환되려면 이 값이 정확히 나와야 한다. */
class TotpTest {

    /** RFC 6238 부록 B의 시험 비밀키(SHA-1): ASCII "12345678901234567890". */
    private static final byte[] RFC_SECRET =
            "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @ParameterizedTest(name = "시각 {0}초 → {1}")
    // RFC 6238 표의 8자리 값 중 마지막 6자리(우리는 6자리를 쓴다)
    @CsvSource({
        "59, 287082",
        "1111111109, 081804",
        "1111111111, 050471",
        "1234567890, 005924",
        "2000000000, 279037",
        "20000000000, 353130"
    })
    void RFC_6238의_시험값과_같은_코드를_만든다(long epochSecond, String expected) {
        long step = Totp.stepAt(Instant.ofEpochSecond(epochSecond));

        assertThat(Totp.codeAt(RFC_SECRET, step)).isEqualTo(expected);
    }

    @Test
    void 앞자리가_0인_코드도_6자리로_채운다() {
        // 위 표의 081804, 005924가 그 경우다.
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(1234567890L))))
                .hasSize(6)
                .startsWith("00");
    }

    @Test
    void 시간_단위는_30초다() {
        assertThat(Totp.stepAt(Instant.ofEpochSecond(29))).isEqualTo(0);
        assertThat(Totp.stepAt(Instant.ofEpochSecond(30))).isEqualTo(1);
        assertThat(Totp.stepAt(Instant.ofEpochSecond(59))).isEqualTo(1);
    }

    // ---- 검증 ----

    private static final Instant NOW = Instant.ofEpochSecond(1_700_000_000L);

    private static String codeAtOffset(long offsetSteps) {
        return Totp.codeAt(RFC_SECRET, Totp.stepAt(NOW) + offsetSteps);
    }

    @Test
    void 지금_단위의_코드는_맞고_그_단위를_돌려준다() {
        assertThat(Totp.match(RFC_SECRET, codeAtOffset(0), NOW, 1)).isEqualTo(Totp.stepAt(NOW));
    }

    @Test
    void 기기_시계가_30초_어긋나도_앞뒤_한_단위까지는_맞는다() {
        assertThat(Totp.match(RFC_SECRET, codeAtOffset(-1), NOW, 1))
                .isEqualTo(Totp.stepAt(NOW) - 1);
        assertThat(Totp.match(RFC_SECRET, codeAtOffset(1), NOW, 1)).isEqualTo(Totp.stepAt(NOW) + 1);
    }

    @Test
    void 두_단위_이상_벗어난_코드는_틀린_것이다() {
        assertThat(Totp.match(RFC_SECRET, codeAtOffset(-2), NOW, 1)).isEqualTo(-1);
        assertThat(Totp.match(RFC_SECRET, codeAtOffset(2), NOW, 1)).isEqualTo(-1);
    }

    @Test
    void 다른_비밀키의_코드는_틀린_것이다() {
        byte[] other = "ABCDEFGHIJKLMNOPQRST".getBytes(StandardCharsets.US_ASCII);

        assertThat(Totp.match(RFC_SECRET, Totp.codeAt(other, Totp.stepAt(NOW)), NOW, 1))
                .isEqualTo(-1);
    }

    @ParameterizedTest
    @CsvSource(
            value = {"NULL", "''", "12345", "1234567", "12345a", "' 123456'", "１２３４５６"},
            nullValues = "NULL")
    void 여섯_자리_숫자가_아니면_틀린_것이다(String code) {
        assertThat(Totp.match(RFC_SECRET, code, NOW, 1)).isEqualTo(-1);
    }

    // ---- 비밀키·등록 주소 ----

    @Test
    void 새_비밀키는_20바이트이고_매번_다르다() {
        byte[] first = Totp.newSecret();

        assertThat(first).hasSize(20);
        assertThat(Totp.newSecret()).isNotEqualTo(first);
    }

    @Test
    void Base32는_RFC_4648_시험값과_같다() {
        assertThat(Base32.encode("".getBytes(StandardCharsets.US_ASCII))).isEmpty();
        assertThat(Base32.encode("f".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MY");
        assertThat(Base32.encode("fo".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXQ");
        assertThat(Base32.encode("foo".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6");
        assertThat(Base32.encode("foob".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YQ");
        assertThat(Base32.encode("fooba".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo("MZXW6YTB");
        assertThat(Base32.encode("foobar".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo("MZXW6YTBOI");
    }

    @Test
    void Base32는_되돌릴_수_있고_소문자와_패딩도_읽는다() {
        byte[] secret = Totp.newSecret();

        assertThat(Totp.fromBase32(Totp.toBase32(secret))).isEqualTo(secret);
        assertThat(Totp.fromBase32("mzxw6ytboi======"))
                .isEqualTo("foobar".getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void 등록_주소는_인증_앱이_읽는_otpauth_형식이다() {
        byte[] secret = RFC_SECRET;

        String uri = Totp.otpauthUri("윱놀이", "admin@example.com", secret);

        assertThat(uri)
                .startsWith("otpauth://totp/%EC%9C%B1%EB%86%80%EC%9D%B4:admin%40example.com?")
                .contains("secret=" + Totp.toBase32(secret))
                .contains("issuer=%EC%9C%B1%EB%86%80%EC%9D%B4")
                .contains("algorithm=SHA1")
                .contains("digits=6")
                .contains("period=30");
    }
}
