package com.ubnori.notification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 메일 설정. provider는 일부러 기본값이 없다: 개발·운영에서 깜빡하고 로그 대체로 돌면 메일이 조용히 안 나가므로, 비어 있으면 서버가 뜨지 않게 한다(local
 * 프로파일만 LOG를 명시한다).
 *
 * @param from 보내는 주소. SES를 쓰면 SES에서 인증한 주소여야 한다.
 * @param appUrl 메일 속 링크가 가리킬 프런트 주소(끝 슬래시 없이)
 */
@Validated
@ConfigurationProperties("ubnori.mail")
public record MailProperties(
        @NotNull MailProvider provider,
        @NotBlank String from,
        @NotBlank @DefaultValue("ap-northeast-2") String region,
        @NotBlank String appUrl,
        @Valid @DefaultValue Retry retry) {

    public MailProperties {
        if (appUrl != null) {
            appUrl = appUrl.replaceAll("/+$", "");
        }
    }

    /**
     * 발송 실패 재시도. 한 번 실패하면 initialBackoff 뒤에 다시 시도하고, 이후로는 대기 시간에 backoffMultiplier를 곱해 늘린다.
     *
     * @param maxAttempts 처음 시도를 포함한 총 시도 횟수
     */
    public record Retry(
            @Min(1) @DefaultValue("3") int maxAttempts,
            @NotNull @DefaultValue("2s") Duration initialBackoff,
            @Min(1) @DefaultValue("5") int backoffMultiplier) {}
}
