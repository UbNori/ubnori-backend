package com.ubnori.realtime;

import com.ubnori.game.state.GameActionApplied;
import java.time.Clock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * 저장된 게임 행동을 그 판의 두 참가자에게 알린다. 서비스가 <b>잠금을 쥔 채</b> 내는 {@link GameActionApplied}를 같은 스레드에서 바로 받아
 * 보내므로, 같은 판의 방송은 상태 번호 순서대로 나간다. 보내지 못해도 상태는 이미 저장됐으니 경고만 남긴다(클라이언트는 건너뛴 번호로 알아채고 {@code sync}로 다시
 * 맞춘다).
 */
@Slf4j
@Component
class GameBroadcaster {

    private final SimpMessagingTemplate template;
    private final Clock clock;

    GameBroadcaster(SimpMessagingTemplate template, Clock clock) {
        this.template = template;
        this.clock = clock;
    }

    @EventListener
    void on(GameActionApplied event) {
        try {
            template.convertAndSend(
                    "/topic/games/" + event.gameId(),
                    GameMessages.ActionMessage.of(
                            event.gameId(), event.applied(), clock.millis(), event.auto()));
        } catch (RuntimeException e) {
            log.warn("대전 방송을 보내지 못했다. gameId={} 원인={}", event.gameId(), e.getClass().getName());
        }
    }
}
