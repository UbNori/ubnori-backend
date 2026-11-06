package com.ubnori.auth.mfa;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 시간 기반 일회용 비밀번호(TOTP, RFC 6238). 구글 OTP·Authy 같은 인증 앱이 모두 이 표준을 쓴다. HMAC-SHA1, 6자리, 30초 단위로, 앱들이
 * 기본으로 가정하는 값이다.
 *
 * <p>직접 구현했지만 표준 문서의 시험값으로 검증한다(테스트 참고).
 */
public final class Totp {

    public static final int DIGITS = 6;
    public static final int STEP_SECONDS = 30;
    private static final int SECRET_BYTES = 20; // 160비트: RFC 4226 권장
    private static final int[] POWERS_OF_TEN = {1, 10, 100, 1_000, 10_000, 100_000, 1_000_000};
    private static final SecureRandom RANDOM = new SecureRandom();

    private Totp() {}

    /** 새 비밀키(무작위 20바이트). */
    public static byte[] newSecret() {
        byte[] secret = new byte[SECRET_BYTES];
        RANDOM.nextBytes(secret);
        return secret;
    }

    /** 앱에 직접 입력할 수 있는 비밀키 문자열(Base32). */
    public static String toBase32(byte[] secret) {
        return Base32.encode(secret);
    }

    public static byte[] fromBase32(String text) {
        return Base32.decode(text);
    }

    /** 이 시각이 속한 30초 단위 번호. */
    public static long stepAt(Instant time) {
        return Math.floorDiv(time.getEpochSecond(), STEP_SECONDS);
    }

    /** 그 시간 단위의 코드(6자리, 앞자리 0 포함). */
    public static String codeAt(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary =
                    ((hash[offset] & 0x7f) << 24)
                            | ((hash[offset + 1] & 0xff) << 16)
                            | ((hash[offset + 2] & 0xff) << 8)
                            | (hash[offset + 3] & 0xff);
            return String.format("%0" + DIGITS + "d", binary % POWERS_OF_TEN[DIGITS]);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA1을 사용할 수 없습니다.", e);
        }
    }

    /**
     * 코드가 맞는 시간 단위를 찾는다. 기기 시계가 조금 어긋나도 되도록 앞뒤 {@code window}단위(기본 ±1 = ±30초)를 함께 본다. 맞는 단위가 없으면
     * -1이다. 비교는 시간이 일정한 방식으로 해서 코드를 한 글자씩 알아내는 공격을 막는다.
     */
    public static long match(byte[] secret, String code, Instant now, int window) {
        if (code == null || !code.matches("\\d{" + DIGITS + "}")) {
            return -1;
        }
        long current = stepAt(now);
        long matched = -1;
        for (long step = current - window; step <= current + window; step++) {
            boolean equal =
                    MessageDigest.isEqual(
                            codeAt(secret, step).getBytes(StandardCharsets.US_ASCII),
                            code.getBytes(StandardCharsets.US_ASCII));
            // 맞는 것을 찾아도 끝까지 돈다(걸리는 시간이 맞고 틀림에 따라 달라지지 않게). 가장 최근 단위를 쓴다.
            if (equal) {
                matched = step;
            }
        }
        return matched;
    }

    /** 인증 앱이 QR로 읽는 등록 주소(otpauth). */
    public static String otpauthUri(String issuer, String account, byte[] secret) {
        String label = encode(issuer) + ":" + encode(account);
        return "otpauth://totp/"
                + label
                + "?secret="
                + toBase32(secret)
                + "&issuer="
                + encode(issuer)
                + "&algorithm=SHA1&digits="
                + DIGITS
                + "&period="
                + STEP_SECONDS;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
