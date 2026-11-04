package com.ubnori.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.global.storage.StorageConfig;
import com.ubnori.global.storage.StorageProperties;
import com.ubnori.verification.dto.UploadUrlRequest;
import com.ubnori.verification.dto.UploadUrlResponse;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** 서명된 URL의 내용을 확인한다. S3에 연결하지 않고 서버 안에서 서명을 계산하므로 네트워크가 필요 없다. */
class VerificationUploadServiceTest {

    private static final StorageProperties PROPERTIES =
            new StorageProperties(
                    "ubnori-test",
                    "ap-northeast-2",
                    URI.create("http://localhost:9090"),
                    "test-access-key",
                    "test-secret-key",
                    Duration.ofMinutes(5),
                    Duration.ofMinutes(5));

    private final S3Presigner presigner = new StorageConfig().s3Presigner(PROPERTIES);
    private final VerificationUploadService service =
            new VerificationUploadService(presigner, PROPERTIES);

    @AfterEach
    void close() {
        presigner.close();
    }

    @ParameterizedTest
    @CsvSource({"application/pdf,pdf", "image/jpeg,jpg", "image/png,png"})
    void 회원별_경로에_종류에_맞는_확장자로_키를_만든다(String contentType, String extension) {
        UploadUrlResponse response =
                service.issueUploadUrl(42L, new UploadUrlRequest(contentType, 1234L));

        assertThat(response.key()).matches("verifications/42/[0-9a-f-]{36}\\." + extension);
    }

    @Test
    void 호출할_때마다_다른_키를_만든다() {
        UploadUrlRequest request = new UploadUrlRequest("application/pdf", 10L);

        assertThat(service.issueUploadUrl(1L, request).key())
                .isNotEqualTo(service.issueUploadUrl(1L, request).key());
    }

    @Test
    void URL은_버킷과_키를_경로로_갖고_5분_뒤_만료된다() {
        Instant before = Instant.now();

        UploadUrlResponse response =
                service.issueUploadUrl(7L, new UploadUrlRequest("application/pdf", 100L));
        URI url = URI.create(response.uploadUrl());

        assertThat(url.getHost()).isEqualTo("localhost");
        assertThat(url.getPort()).isEqualTo(9090);
        assertThat(url.getPath()).isEqualTo("/ubnori-test/" + response.key());
        assertThat(query(url)).containsEntry("X-Amz-Expires", "300");
        assertThat(response.expiresAt())
                .isBetween(before.plusSeconds(295), Instant.now().plusSeconds(305));
    }

    @Test
    void 파일_종류와_크기가_서명에_묶인다() {
        UploadUrlResponse response =
                service.issueUploadUrl(7L, new UploadUrlRequest("image/png", 5_000_000L));

        List<String> signed =
                Arrays.asList(
                        query(URI.create(response.uploadUrl()))
                                .get("X-Amz-SignedHeaders")
                                .split(";"));

        // 서명된 헤더와 값이 다르게 올리면 S3가 거절한다. 그래서 10MB 제한이 서버를 거치지 않고도 지켜진다.
        assertThat(signed).contains("content-type", "content-length", "host");
    }

    @Test
    void 클라이언트가_실어야_하는_헤더만_알려_준다() {
        UploadUrlResponse response =
                service.issueUploadUrl(7L, new UploadUrlRequest("image/jpeg", 100L));

        assertThat(response.headers()).containsOnly(Map.entry("Content-Type", "image/jpeg"));
    }

    private static Map<String, String> query(URI url) {
        return Arrays.stream(url.getRawQuery().split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(
                        Collectors.toMap(
                                p -> p[0],
                                p ->
                                        java.net.URLDecoder.decode(
                                                p[1], java.nio.charset.StandardCharsets.UTF_8)));
    }
}
