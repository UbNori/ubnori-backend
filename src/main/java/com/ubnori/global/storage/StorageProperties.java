package com.ubnori.global.storage;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 파일 저장소(S3) 설정. 개발·운영은 endpoint와 키를 비워 두고 AWS 기본 자격 증명(서버에 붙은 역할)을 쓴다. 로컬에서는 S3Mock의 주소와 가짜 키를
 * 넣는다.
 *
 * @param endpoint 비어 있으면 AWS의 실제 S3. 값이 있으면 그 주소(S3Mock 등)를 경로 방식(host/bucket/key)으로 쓴다.
 */
@Validated
@ConfigurationProperties("ubnori.storage")
public record StorageProperties(
        @NotBlank String bucket,
        @NotBlank @DefaultValue("ap-northeast-2") String region,
        URI endpoint,
        String accessKey,
        String secretKey,
        @NotNull @DefaultValue("5m") Duration uploadUrlTtl,
        @NotNull @DefaultValue("5m") Duration viewUrlTtl) {

    public StorageProperties {
        boolean hasAccessKey = accessKey != null && !accessKey.isBlank();
        boolean hasSecretKey = secretKey != null && !secretKey.isBlank();
        if (hasAccessKey != hasSecretKey) {
            throw new IllegalArgumentException(
                    "ubnori.storage.access-key와 secret-key는 둘 다 쓰거나 둘 다 비워야 합니다.");
        }
    }

    /** 키가 있으면 그 키로 서명하고(로컬), 없으면 AWS 기본 자격 증명을 쓴다. */
    public boolean hasStaticCredentials() {
        return accessKey != null && !accessKey.isBlank();
    }
}
