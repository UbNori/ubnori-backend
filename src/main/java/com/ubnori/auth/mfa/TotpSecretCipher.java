package com.ubnori.auth.mfa;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * TOTP 비밀키를 DB에 저장하기 전에 암호화한다(AES-256-GCM). DB가 유출돼도 키(환경변수)가 없으면 비밀키를 알 수 없다. 암호문에 회원 번호를
 * 묶어서(AAD), 다른 관리자의 암호문을 자기 줄에 복사해 넣어도 복호화가 실패한다.
 */
@Component
public class TotpSecretCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public TotpSecretCipher(MfaProperties properties) {
        this.key = new SecretKeySpec(properties.keyBytes(), "AES");
    }

    /** 암호화해 base64 문자열(IV + 암호문)로 돌려준다. */
    public String encrypt(byte[] secret, long userId) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(userId));
            byte[] encrypted = cipher.doFinal(secret);
            return Base64.getEncoder()
                    .encodeToString(
                            ByteBuffer.allocate(iv.length + encrypted.length)
                                    .put(iv)
                                    .put(encrypted)
                                    .array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("비밀키를 암호화하지 못했습니다.", e);
        }
    }

    /**
     * @throws IllegalStateException 키가 다르거나 값이 바뀌었거나 다른 회원의 값일 때
     */
    public byte[] decrypt(String stored, long userId) {
        try {
            byte[] bytes = Base64.getDecoder().decode(stored);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(
                    Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES));
            cipher.updateAAD(aad(userId));
            return cipher.doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("비밀키를 복호화하지 못했습니다.", e);
        }
    }

    private static byte[] aad(long userId) {
        return ("admin-totp:" + userId).getBytes(StandardCharsets.UTF_8);
    }
}
