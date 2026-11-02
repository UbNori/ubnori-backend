package com.ubnori.verification;

import com.ubnori.global.storage.StorageProperties;
import com.ubnori.verification.dto.UploadUrlRequest;
import com.ubnori.verification.dto.UploadUrlResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

@Service
@RequiredArgsConstructor
public class VerificationUploadService {

    private final S3Presigner presigner;
    private final StorageProperties properties;

    /**
     * 증명서를 S3에 직접 올릴 수 있는 URL을 만든다.
     *
     * <p>파일 종류와 크기를 서명에 묶는다. 서명된 값과 다른 종류나 크기로 올리면 S3가 거절하므로, 서버를 거치지 않아도 10MB 제한과 종류 제한이 지켜진다. 키는
     * 회원별 경로에 추측할 수 없는 이름을 붙여, 남의 파일을 덮어쓰거나 짐작할 수 없게 한다. 요청 값 검증은 {@link UploadUrlRequest}에서 끝난 상태로
     * 받는다.
     */
    public UploadUrlResponse issueUploadUrl(Long userId, UploadUrlRequest request) {
        String contentType = request.contentType();
        String key =
                "verifications/%d/%s.%s"
                        .formatted(
                                userId,
                                UUID.randomUUID(),
                                UploadPolicy.EXTENSIONS.get(contentType));

        PutObjectRequest putObject =
                PutObjectRequest.builder()
                        .bucket(properties.bucket())
                        .key(key)
                        .contentType(contentType)
                        .contentLength(request.sizeBytes())
                        .build();
        PresignedPutObjectRequest presigned =
                presigner.presignPutObject(
                        PutObjectPresignRequest.builder()
                                .signatureDuration(properties.uploadUrlTtl())
                                .putObjectRequest(putObject)
                                .build());

        return new UploadUrlResponse(
                presigned.url().toString(),
                key,
                presigned.expiration(),
                requiredHeaders(presigned));
    }

    /**
     * 클라이언트가 직접 실어야 하는 서명 헤더. host와 content-length는 브라우저가 알아서 붙이므로 뺀다. 서명에 실제로 들어간 헤더에서 뽑아, 서명과 안내가
     * 어긋나지 않는다.
     */
    private static Map<String, String> requiredHeaders(PresignedPutObjectRequest presigned) {
        Map<String, String> headers = new LinkedHashMap<>();
        presigned
                .signedHeaders()
                .forEach(
                        (name, values) -> {
                            String lower = name.toLowerCase();
                            if (!lower.equals("host") && !lower.equals("content-length")) {
                                headers.put(canonical(lower), String.join(",", values));
                            }
                        });
        return headers;
    }

    private static String canonical(String lowerCaseName) {
        return lowerCaseName.equals("content-type") ? "Content-Type" : lowerCaseName;
    }
}
