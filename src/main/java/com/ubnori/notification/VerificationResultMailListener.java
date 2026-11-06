package com.ubnori.notification;

import com.ubnori.verification.VerificationRequestRepository;
import com.ubnori.verification.VerificationReviewedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 심사 결과를 신청자에게 메일로 알린다.
 *
 * <p>두 가지를 지킨다. ① <b>커밋된 뒤에만</b> 보낸다. 심사가 롤백되면 "승인되었어요" 메일이 나가면 안 된다. ② <b>별도 스레드</b>에서 보낸다. 메일 서버가
 * 느리거나 재시도로 기다려도 관리자의 승인·반려 요청이 늦어지거나 실패하지 않는다. 메일을 끝내 보내지 못해도 심사 결과는 그대로이고, 신청자는 앱의 인증 현황에서 결과를 볼
 * 수 있다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VerificationResultMailListener {

    private final VerificationRequestRepository requestRepository;
    private final VerificationResultMailComposer composer;
    private final MailDispatcher dispatcher;

    @Async("mailExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(VerificationReviewedEvent event) {
        try {
            // 커밋이 끝난 뒤 새로 읽는다(이벤트에는 번호만 담겨 있다).
            var request =
                    requestRepository
                            .findDetailById(event.requestId())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "신청을 찾을 수 없습니다: " + event.requestId()));
            dispatcher.send(composer.compose(request));
            log.info("심사 결과 메일을 보냈습니다. requestId={}, result={}", event.requestId(), event.result());
        } catch (Exception e) {
            // 메일 실패가 어디에도 번지지 않게 여기서 끝낸다. 운영에서 알림을 걸 수 있도록 오류로 남긴다.
            log.error(
                    "심사 결과 메일을 보내지 못했습니다. requestId={}, userId={}, result={}",
                    event.requestId(),
                    event.userId(),
                    event.result(),
                    e);
        }
    }
}
