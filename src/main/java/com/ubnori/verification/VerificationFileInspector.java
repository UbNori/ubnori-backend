package com.ubnori.verification;

import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.storage.StorageProperties;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * 신청에 붙인 파일이 쓸 수 있는 파일인지 S3에서 직접 확인하고 해시를 계산한다. 키는 클라이언트가 보낸 값이라 믿지 않는다: 이 회원의 업로드 경로인지, 실제로 올라와
 * 있는지, 허용한 종류와 크기인지 본다. 해시도 클라이언트가 보낸 값이 아니라 서버가 파일을 읽어 만든다.
 */
@Component
@RequiredArgsConstructor
class VerificationFileInspector {

    /** 확인을 마친 파일. */
    record InspectedFile(String key, String sha256) {}

    private final S3Client s3;
    private final StorageProperties properties;

    InspectedFile inspect(Long userId, String key) {
        if (!keyPattern(userId).matcher(key).matches()) {
            throw invalid("올바르지 않은 파일입니다. 업로드한 파일의 키를 그대로 보내 주세요.");
        }
        try {
            HeadObjectResponse head = head(key);
            checkSizeAndType(key, head);
            return new InspectedFile(key, sha256(key));
        } catch (SdkException | IOException e) {
            throw new BusinessException(VerificationErrorCode.STORAGE_UNAVAILABLE);
        }
    }

    /** 이 회원의 경로(verifications/{회원 번호}/)에 우리가 발급한 이름(UUID.확장자)만 받는다. */
    private static Pattern keyPattern(Long userId) {
        return Pattern.compile(
                "verifications/%d/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(pdf|jpg|png)"
                        .formatted(userId));
    }

    private HeadObjectResponse head(String key) {
        try {
            return s3.headObject(b -> b.bucket(properties.bucket()).key(key));
        } catch (NoSuchKeyException e) {
            throw invalid("파일을 찾을 수 없습니다. 업로드가 끝났는지 확인해 주세요.");
        }
    }

    private static void checkSizeAndType(String key, HeadObjectResponse head) {
        Long size = head.contentLength();
        if (size == null || size <= 0) {
            throw invalid("비어 있는 파일은 쓸 수 없습니다.");
        }
        if (size > UploadPolicy.MAX_SIZE_BYTES) {
            throw invalid("파일은 10MB 이하여야 합니다.");
        }
        String extension = key.substring(key.lastIndexOf('.') + 1);
        if (!extension.equals(UploadPolicy.EXTENSIONS.get(head.contentType()))) {
            throw invalid("PDF, JPG, PNG 파일만 쓸 수 있습니다.");
        }
    }

    /** 파일 내용을 읽어 SHA-256을 계산한다(최대 10MB). 소문자 16진수 64자. */
    private String sha256(String key) throws IOException {
        MessageDigest digest = newDigest();
        GetObjectRequest request =
                GetObjectRequest.builder().bucket(properties.bucket()).key(key).build();
        try (InputStream in = s3.getObject(request)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            // 모든 자바 구현이 SHA-256을 제공한다.
            throw new IllegalStateException(e);
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(VerificationErrorCode.INVALID_DOCUMENT, message);
    }
}
