package com.ubnori.notification;

import lombok.extern.slf4j.Slf4j;

/**
 * 메일을 보내고, 일시적인 오류면 기다렸다가 다시 보낸다(대기 시간은 시도할 때마다 늘어난다). 다시 보내도 소용없는 오류(주소 거절 등)는 바로 포기한다. 이 객체는 호출한
 * 스레드에서 기다리므로 비동기 스레드({@code mailExecutor})에서 불러야 한다.
 *
 * <p>재시도는 메모리에서만 한다. 재시도 중에 서버가 내려가면 그 메일은 사라진다(앱에서는 현황으로 결과를 볼 수 있다). 유실이 문제가 되면 발송할 메일을 DB에 쌓아 두고
 * 보내는 방식으로 바꾼다.
 */
@Slf4j
public class MailDispatcher {

    /** 기다리는 방법. 테스트에서 실제로 기다리지 않게 바꿀 수 있다. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(java.time.Duration duration) throws InterruptedException;
    }

    private final MailSender sender;
    private final MailProperties.Retry retry;
    private final Sleeper sleeper;

    public MailDispatcher(MailSender sender, MailProperties.Retry retry, Sleeper sleeper) {
        this.sender = sender;
        this.retry = retry;
        this.sleeper = sleeper;
    }

    /**
     * @throws MailSendException 재시도를 다 썼거나 다시 보내도 소용없는 오류일 때
     */
    public void send(MailMessage message) {
        java.time.Duration backoff = retry.initialBackoff();
        for (int attempt = 1; ; attempt++) {
            try {
                sender.send(message);
                return;
            } catch (MailSendException e) {
                if (!e.isRetryable() || attempt >= retry.maxAttempts()) {
                    throw e;
                }
                log.warn(
                        "메일 발송 실패({}/{}), {} 뒤에 다시 시도합니다: {}",
                        attempt,
                        retry.maxAttempts(),
                        backoff,
                        e.getMessage());
                try {
                    sleeper.sleep(backoff);
                } catch (InterruptedException interrupted) {
                    // 서버가 내려가는 중이다. 더 기다리지 않고 멈춘다.
                    Thread.currentThread().interrupt();
                    throw new MailSendException("재시도를 기다리다 중단되었습니다", interrupted, false);
                }
                backoff = backoff.multipliedBy(retry.backoffMultiplier());
            }
        }
    }
}
