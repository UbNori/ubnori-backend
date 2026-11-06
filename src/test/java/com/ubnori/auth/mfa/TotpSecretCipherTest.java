package com.ubnori.auth.mfa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TotpSecretCipherTest {

    private static final String KEY =
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
    private static final String OTHER_KEY =
            Base64.getEncoder().encodeToString("fedcba9876543210fedcba9876543210".getBytes());

    private static MfaProperties properties(String key) {
        return new MfaProperties("윱놀이", key, Duration.ofHours(12), 5, Duration.ofMinutes(15));
    }

    private final TotpSecretCipher cipher = new TotpSecretCipher(properties(KEY));

    @Test
    void 암호화한_비밀키를_같은_회원이_복호화하면_원래_값이다() {
        byte[] secret = Totp.newSecret();

        assertThat(cipher.decrypt(cipher.encrypt(secret, 7L), 7L)).isEqualTo(secret);
    }

    @Test
    void 저장되는_값에는_비밀키가_그대로_들어_있지_않다() {
        byte[] secret = Totp.newSecret();

        String stored = cipher.encrypt(secret, 7L);

        assertThat(stored).doesNotContain(Totp.toBase32(secret));
        // 비밀키 20바이트가 그대로 이어서 들어 있지 않다(바이트를 글자 하나씩 대응시켜 이어진 덩어리로 찾는다).
        String decoded =
                new String(
                        Base64.getDecoder().decode(stored),
                        java.nio.charset.StandardCharsets.ISO_8859_1);
        assertThat(decoded)
                .doesNotContain(new String(secret, java.nio.charset.StandardCharsets.ISO_8859_1));
        assertThat(stored.length()).isLessThanOrEqualTo(200); // 컬럼 길이(200)에 들어간다
    }

    @Test
    void 같은_비밀키도_암호화할_때마다_다른_값이_나온다() {
        byte[] secret = Totp.newSecret();

        assertThat(cipher.encrypt(secret, 7L)).isNotEqualTo(cipher.encrypt(secret, 7L));
    }

    @Test
    void 다른_회원의_줄로_옮긴_암호문은_복호화되지_않는다() {
        String stored = cipher.encrypt(Totp.newSecret(), 7L);

        assertThatThrownBy(() -> cipher.decrypt(stored, 8L))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 다른_키로는_복호화되지_않는다() {
        String stored = cipher.encrypt(Totp.newSecret(), 7L);

        assertThatThrownBy(() -> new TotpSecretCipher(properties(OTHER_KEY)).decrypt(stored, 7L))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 값이_바뀌었거나_깨졌으면_복호화되지_않는다() {
        byte[] bytes = Base64.getDecoder().decode(cipher.encrypt(Totp.newSecret(), 7L));
        bytes[bytes.length - 1] ^= 0x01; // 마지막 바이트(인증 태그) 한 비트를 바꾼다
        String tampered = Base64.getEncoder().encodeToString(bytes);

        assertThatThrownBy(() -> cipher.decrypt(tampered, 7L))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt("not-base64!!", 7L))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt("", 7L)).isInstanceOf(IllegalStateException.class);
    }

    // ---- 설정 검증 ----

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "not-base64!!", "c2hvcnQ="})
    void 암호화_키가_없거나_형식이_틀리거나_짧으면_서버가_뜨지_않는다(String key) {
        assertThatThrownBy(() -> properties(key))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MFA_ENCRYPTION_KEY");
    }

    @Test
    void 키가_32바이트가_아니면_길어도_거절한다() {
        String tooLong = Base64.getEncoder().encodeToString(new byte[48]);

        assertThatThrownBy(() -> properties(tooLong)).isInstanceOf(IllegalArgumentException.class);
    }
}
