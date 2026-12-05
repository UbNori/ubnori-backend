package com.ubnori.match;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 매칭 검사기. 주기적으로 줄을 훑어 짝을 짓는다. 모든 서버가 돌리며(리더 선출 없음), 같은 사람이 두 판에 들어가지 않는 것은 {@link
 * MatchQueue#claim}이 지킨다.
 */
@Slf4j
@Component
public class MatchScanner {

    private final MatchService service;

    MatchScanner(MatchService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${ubnori.match.scan-interval:1s}")
    public void scan() {
        try {
            scanOnce();
        } catch (RuntimeException e) {
            // 예약 실행이 예외로 멈추지 않게 한다(다음 주기에 다시 한다). Redis 오류 등.
            log.warn("매칭 검사에 실패했다. 다음 주기에 다시 한다.", e);
        }
    }

    /** 줄을 한 번 훑는다. @return 만든 판의 수 */
    public int scanOnce() {
        return service.matchOnce();
    }
}
