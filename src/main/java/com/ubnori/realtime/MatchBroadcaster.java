package com.ubnori.realtime;

import com.ubnori.match.MatchFoundEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * 짝이 지어졌음을 그 사람에게 알린다({@code /user/queue/match}). 보내지 못해도 판은 이미 만들어졌으니 경고만 남긴다. 클라이언트는 {@code GET
 * /api/matches/queue}로 같은 판을 찾을 수 있다.
 *
 * <p>여러 서버에서 개인 메시지를 이어 주는 것은 #37의 일이다. 그 전에는 연결을 들고 있는 서버가 짝을 지은 서버일 때만 바로 도착하고, 아니면 {@code GET}으로
 * 확인한다.
 */
@Slf4j
@Component
class MatchBroadcaster {

    static final String DESTINATION = "/queue/match";

    private final SimpMessagingTemplate template;

    MatchBroadcaster(SimpMessagingTemplate template) {
        this.template = template;
    }

    @EventListener
    void on(MatchFoundEvent event) {
        try {
            template.convertAndSendToUser(
                    String.valueOf(event.userId()),
                    DESTINATION,
                    MatchMessages.MatchFoundMessage.of(event));
        } catch (RuntimeException e) {
            log.warn("MATCH_FOUND를 보내지 못했다. user={} 원인={}", event.userId(), e.getClass().getName());
        }
    }
}
