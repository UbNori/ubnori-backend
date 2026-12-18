package com.ubnori.match;

import com.ubnori.user.UserSuspendedEvent;
import com.ubnori.user.UserWithdrawnEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 정지하거나 탈퇴한 회원을 빠른 대전 줄에서 빼고 친선전 방을 없앤다. 그대로 두면 줄에 남아 다른 회원과 짝지어질 수 있다.
 *
 * <p>진행 중인 판은 건드리지 않는다. 정지한 회원은 행동할 수 없어 제한 시간 초과로 몰수패가 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class SuspensionListener {

    private final MatchQueue queue;
    private final RoomStore rooms;

    /** 정지가 커밋된 뒤에 한다. 정리에 실패해도 정지는 그대로다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(UserSuspendedEvent event) {
        cleanUp(event.userId(), "정지한");
    }

    /** 탈퇴가 커밋된 뒤에 한다. 정지와 같은 정리다. 정리에 실패해도 탈퇴는 그대로다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(UserWithdrawnEvent event) {
        cleanUp(event.userId(), "탈퇴한");
    }

    private void cleanUp(long userId, String reason) {
        quietly(reason, "대기열", userId, () -> queue.leave(userId));
        quietly(reason, "친선전 방", userId, () -> rooms.cancel(userId));
    }

    private static void quietly(String reason, String what, long userId, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException e) {
            log.warn("{} 회원의 {}을(를) 정리하지 못했습니다. userId={}", reason, what, userId, e);
        }
    }
}
