package com.ubnori.global.storage;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration
@EnableConfigurationProperties(StorageProperties.class)
public class StorageConfig {

    /**
     * 서명된 URL을 만드는 도구. 서명은 이 서버 안에서 계산하므로 S3에 연결하지 않고, 파일 전송은 브라우저가 URL로 S3에 직접 한다. 서버가 내려갈 때 자원을
     * 닫는다.
     */
    @Bean(destroyMethod = "close")
    public S3Presigner s3Presigner(StorageProperties properties) {
        S3Presigner.Builder builder =
                S3Presigner.builder()
                        .region(Region.of(properties.region()))
                        .credentialsProvider(credentials(properties));
        URI endpoint = properties.endpoint();
        if (endpoint != null) {
            // S3Mock 같은 대체품은 버킷 이름을 주소의 일부(host/bucket/key)로 받는다.
            builder.endpointOverride(endpoint).serviceConfiguration(pathStyle());
        }
        return builder.build();
    }

    /** 올린 파일을 확인(존재·크기·종류)하고 내용을 읽어 해시를 계산하는 데 쓴다. 이때만 S3에 연결한다. */
    @Bean(destroyMethod = "close")
    public S3Client s3Client(StorageProperties properties) {
        S3ClientBuilder builder =
                S3Client.builder()
                        .region(Region.of(properties.region()))
                        .credentialsProvider(credentials(properties));
        URI endpoint = properties.endpoint();
        if (endpoint != null) {
            builder.endpointOverride(endpoint).serviceConfiguration(pathStyle());
        }
        return builder.build();
    }

    private static AwsCredentialsProvider credentials(StorageProperties properties) {
        return properties.hasStaticCredentials()
                ? StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()))
                : DefaultCredentialsProvider.builder().build();
    }

    private static S3Configuration pathStyle() {
        return S3Configuration.builder().pathStyleAccessEnabled(true).build();
    }
}
