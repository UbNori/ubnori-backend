package com.ubnori.game.state;

import com.ubnori.global.exception.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 마감 검사기. 주기적으로 마감 색인({@link DeadlineIndex})에서 지난 항목을 읽어, 그 판을 {@link GameSessionService}의 같은 길(잠금
 * → 다시 읽기 → 판정 → 저장)로 처리한다.
 *
 * <p>모든 서버가 검사한다(리더 선출 없음). 색인은 힌트이고 서비스가 잠금 안에서 상태를 다시 확인하므로 서버 둘이 같은 항목을 집어도 한 번만 반영된다.
 */
@Slf4j
@Component
public class GameTimerScanner {

    /** 한 번에 처리하는 항목 수. */
    static final int BATCH = 50;

    /** 예상 못 한 예외를 낸 항목을 미루는 시간(같은 항목이 매 주기마다 터지는 것을 막는다). */
    static final Duration POISON_DELAY = Duration.ofSeconds(5);

    private final DeadlineIndex index;
    private final GameSessionService service;
    private final Clock clock;

    GameTimerScanner(DeadlineIndex index, GameSessionService service, Clock clock) {
        this.index = index;
        this.service = service;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${ubnori.game.timer.scan-interval:500ms}")
    public void scan() {
        try {
            scanOnce();
        } catch (RuntimeException e) {
            // 예약 실행이 예외로 멈추지 않게 한다(다음 주기에 다시 한다). Redis 오류 등.
            log.warn("마감 검사에 실패했다. 다음 주기에 다시 한다.", e);
        }
    }

    /**
     * 지난 항목을 한 번 훑는다.
     *
     * @return 처리를 마친 항목 수. 잠금을 못 잡아 남겨 둔 항목과 예외로 미룬 항목은 세지 않는다
     */
    public int scanOnce() {
        Instant now = clock.instant();
        int handled = 0;
        for (String member : index.due(now, BATCH)) {
            try {
                handle(member, now);
                handled += 1;
            } catch (BusinessException e) {
                // GAME_BUSY: 다른 요청이 처리 중이다. 항목을 그대로 두면 다음 주기에 다시 본다.
                log.debug("마감 처리를 미룬다. member={} 원인={}", member, e.getErrorCode());
            } catch (RuntimeException e) {
                log.warn(
                        "마감 항목 처리 중 예상하지 못한 오류. {}초 미룬다. member={}",
                        POISON_DELAY.toSeconds(),
                        member,
                        e);
                postponeQuietly(member, now.plus(POISON_DELAY));
            }
        }
        return handled;
    }

    private void handle(String member, Instant now) {
        String[] parts = member.split(":", -1);
        if (parts.length == 2 && parts[0].equals("TURN") && !parts[1].isEmpty()) {
            service.runTurnTimeout(parts[1], now);
            return;
        }
        if (parts.length == 3
                && parts[0].equals("ABSENT")
                && !parts[1].isEmpty()
                && (parts[2].equals("0") || parts[2].equals("1"))) {
            service.runAbsence(parts[1], Integer.parseInt(parts[2]), now);
            return;
        }
        log.warn("알 수 없는 마감 항목을 지운다. member={}", member);
        index.remove(member);
    }

    private void postponeQuietly(String member, Instant due) {
        try {
            index.postpone(member, due);
        } catch (RuntimeException e) {
            log.warn("마감 항목을 미루지 못했다. member={}", member, e);
        }
    }
}
