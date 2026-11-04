package com.ubnori.verification;

/**
 * 학적 인증 심사(승인·반려)가 끝났다는 알림. 심사와 같은 트랜잭션에서 발행되므로, 받는 쪽은
 * {@code @TransactionalEventListener(AFTER_COMMIT)}으로 받아야 커밋된 뒤에만 반응한다(예: 결과 메일 발송).
 *
 * @param rejectReason 반려일 때만 값이 있다.
 */
public record VerificationReviewedEvent(
        Long requestId, Long userId, VerificationStatus result, RejectReason rejectReason) {}
