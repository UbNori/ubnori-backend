package com.ubnori.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

@Slf4j
@Configuration
@EnableAsync
@EnableConfigurationProperties(MailProperties.class)
public class MailConfig {

    /**
     * 메일 발송 전용 스레드. 발송(과 재시도 대기)이 요청 스레드나 다른 작업을 막지 않게 따로 둔다. 대기열이 가득 차면 요청을 막지 않고 그 메일을 버린다(오류
     * 로그). 서버가 내려갈 때는 진행 중인 발송을 잠시 기다려 준다.
     */
    @Bean(name = "mailExecutor")
    ThreadPoolTaskExecutor mailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("mail-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(200);
        executor.setRejectedExecutionHandler(
                (task, pool) -> log.error("메일 대기열이 가득 차 발송하지 못했습니다. 대기 중인 메일이 너무 많습니다."));
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

    /**
     * 설정의 provider에 따라 발송기를 고른다. 속성 검증이 먼저 일어나므로 provider를 빼먹으면 "ubnori.mail.provider 값이 없다"는 분명한
     * 오류로 서버가 뜨지 않는다. SES 발송기는 서버가 내려갈 때 SES 연결을 닫는다.
     */
    @Bean
    MailSender mailSender(MailProperties properties) {
        return switch (properties.provider()) {
            case LOG -> new LoggingMailSender();
            case SES ->
                    new SesMailSender(
                            SesV2Client.builder()
                                    .region(Region.of(properties.region()))
                                    .credentialsProvider(
                                            DefaultCredentialsProvider.builder().build())
                                    .build(),
                            properties.from());
        };
    }

    @Bean
    MailDispatcher mailDispatcher(MailSender sender, MailProperties properties) {
        return new MailDispatcher(sender, properties.retry(), duration -> Thread.sleep(duration));
    }
}
