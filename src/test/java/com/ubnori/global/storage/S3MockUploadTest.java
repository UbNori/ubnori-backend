package com.ubnori.global.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.verification.VerificationUploadService;
import com.ubnori.verification.dto.UploadUrlRequest;
import com.ubnori.verification.dto.UploadUrlResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * 발급한 URL로 실제로 파일이 올라가는지 S3Mock(로컬 개발과 같은 도구)에 올려 확인한다. S3Mock은 서명을 검증하지 않으므로 서명이 맞는지는 {@code
 * VerificationUploadServiceTest}가 서명된 헤더로 확인하고, 여기서는 URL 형식·경로·헤더가 S3 방식으로 통하는지를 본다.
 */
class S3MockUploadTest {

    private static final String BUCKET = "ubnori-local";

    private static final GenericContainer<?> S3 =
            new GenericContainer<>(DockerImageName.parse("adobe/s3mock:5"))
                    .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", BUCKET)
                    .withExposedPorts(9090)
                    .waitingFor(Wait.forHttp("/").forStatusCode(200));

    private static S3Presigner presigner;
    private static VerificationUploadService service;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void start() {
        S3.start();
        StorageProperties properties =
                new StorageProperties(
                        BUCKET,
                        "ap-northeast-2",
                        URI.create("http://" + S3.getHost() + ":" + S3.getMappedPort(9090)),
                        "test-access-key",
                        "test-secret-key",
                        Duration.ofMinutes(5),
                        Duration.ofMinutes(5));
        presigner = new StorageConfig().s3Presigner(properties);
        service = new VerificationUploadService(presigner, properties);
    }

    @AfterAll
    static void stop() {
        presigner.close();
        S3.stop();
    }

    @Test
    void 발급한_URL과_헤더로_올리면_같은_내용이_저장된다() throws Exception {
        byte[] content = "%PDF-1.4 테스트 증명서".getBytes();
        UploadUrlResponse issued =
                service.issueUploadUrl(
                        5L, new UploadUrlRequest("application/pdf", (long) content.length));

        HttpRequest.Builder put =
                HttpRequest.newBuilder(URI.create(issued.uploadUrl()))
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(content));
        issued.headers().forEach(put::header);
        HttpResponse<String> uploaded =
                http.send(put.build(), HttpResponse.BodyHandlers.ofString());

        assertThat(uploaded.statusCode()).isEqualTo(200);
        String objectUrl =
                "http://%s:%d/%s/%s"
                        .formatted(S3.getHost(), S3.getMappedPort(9090), BUCKET, issued.key());
        HttpResponse<byte[]> stored =
                http.send(
                        HttpRequest.newBuilder(URI.create(objectUrl)).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
        assertThat(stored.statusCode()).isEqualTo(200);
        assertThat(stored.body()).isEqualTo(content);
        assertThat(stored.headers().firstValue("Content-Type")).hasValue("application/pdf");
    }
}
