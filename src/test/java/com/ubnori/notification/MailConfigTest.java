package com.ubnori.notification;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 메일 설정 규칙: 개발·운영에서 방식을 정하지 않으면 서버가 뜨지 않고, 정한 방식에 맞는 발송기가 쓰인다. */
class MailConfigTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(MailConfig.class);

    private static final String[] COMMON = {
        "ubnori.mail.from=no-reply@ubnori.example", "ubnori.mail.app-url=https://ubnori.example"
    };

    @Test
    void 방식을_정하지_않으면_서버가_뜨지_않는다() {
        runner.withPropertyValues(COMMON)
                .run(
                        context -> {
                            assertThat(context).hasFailed();
                            assertThat(context.getStartupFailure())
                                    .hasStackTraceContaining("provider");
                        });
    }

    @Test
    void 방식이_빈_문자열이어도_서버가_뜨지_않는다() {
        // 환경변수 MAIL_PROVIDER를 깜빡해 빈 값이 들어온 경우
        runner.withPropertyValues(COMMON)
                .withPropertyValues("ubnori.mail.provider=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void 보내는_주소나_링크_주소가_없으면_서버가_뜨지_않는다() {
        runner.withPropertyValues("ubnori.mail.provider=log")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void log면_로그_발송기가_쓰인다() {
        runner.withPropertyValues(COMMON)
                .withPropertyValues("ubnori.mail.provider=log")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context.getBean(MailSender.class))
                                    .isInstanceOf(LoggingMailSender.class);
                        });
    }

    @Test
    void ses면_SES_발송기가_쓰인다() {
        runner.withPropertyValues(COMMON)
                .withPropertyValues("ubnori.mail.provider=ses")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context.getBean(MailSender.class))
                                    .isInstanceOf(SesMailSender.class);
                        });
    }

    @Test
    void 재시도_기본값은_세_번_2초_5배() {
        runner.withPropertyValues(COMMON)
                .withPropertyValues("ubnori.mail.provider=log")
                .run(
                        context -> {
                            MailProperties.Retry retry =
                                    context.getBean(MailProperties.class).retry();
                            assertThat(retry.maxAttempts()).isEqualTo(3);
                            assertThat(retry.initialBackoff())
                                    .isEqualTo(java.time.Duration.ofSeconds(2));
                            assertThat(retry.backoffMultiplier()).isEqualTo(5);
                        });
    }
}
