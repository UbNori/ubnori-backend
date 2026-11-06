package com.ubnori.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MailDispatcherTest {

    private static final MailMessage MAIL = new MailMessage("a@example.com", "제목", "본문");
    private static final MailProperties.Retry RETRY =
            new MailProperties.Retry(3, Duration.ofSeconds(1), 5);

    /** 정해 둔 횟수만큼 실패하다가 성공하는 발송기. */
    static class FlakySender implements MailSender {
        int attempts;
        final int failures;
        final boolean retryable;

        FlakySender(int failures, boolean retryable) {
            this.failures = failures;
            this.retryable = retryable;
        }

        @Override
        public void send(MailMessage message) {
            attempts++;
            if (attempts <= failures) {
                throw new MailSendException("실패 " + attempts, null, retryable);
            }
        }
    }

    private final List<Duration> waits = new ArrayList<>();

    private MailDispatcher dispatcher(MailSender sender) {
        return new MailDispatcher(sender, RETRY, waits::add);
    }

    @Test
    void 처음에_성공하면_기다리지_않는다() {
        FlakySender sender = new FlakySender(0, true);

        dispatcher(sender).send(MAIL);

        assertThat(sender.attempts).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void 일시적으로_실패하면_대기_시간을_늘려_가며_다시_보내고_성공하면_멈춘다() {
        FlakySender sender = new FlakySender(2, true);

        dispatcher(sender).send(MAIL);

        assertThat(sender.attempts).isEqualTo(3);
        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(5));
    }

    @Test
    void 횟수를_다_쓰면_마지막_오류를_던진다() {
        FlakySender sender = new FlakySender(10, true);

        assertThatThrownBy(() -> dispatcher(sender).send(MAIL))
                .isInstanceOf(MailSendException.class)
                .hasMessage("실패 3");

        assertThat(sender.attempts).isEqualTo(3);
        assertThat(waits).hasSize(2);
    }

    @Test
    void 다시_보내도_소용없는_오류는_바로_포기한다() {
        FlakySender sender = new FlakySender(10, false);

        assertThatThrownBy(() -> dispatcher(sender).send(MAIL))
                .isInstanceOf(MailSendException.class);

        assertThat(sender.attempts).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void 기다리다_중단되면_재시도를_멈추고_중단_표시를_남긴다() {
        FlakySender sender = new FlakySender(10, true);
        MailDispatcher interrupted =
                new MailDispatcher(
                        sender,
                        RETRY,
                        d -> {
                            throw new InterruptedException();
                        });

        assertThatThrownBy(() -> interrupted.send(MAIL))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("중단");

        assertThat(sender.attempts).isEqualTo(1);
        assertThat(Thread.interrupted()).isTrue();
    }
}
