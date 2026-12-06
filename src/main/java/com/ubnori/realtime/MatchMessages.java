package com.ubnori.realtime;

import com.ubnori.game.state.GameMode;
import com.ubnori.match.MatchFoundEvent;
import com.ubnori.match.MatchView;

/** 매칭이 클라이언트와 주고받는 메시지 모양. */
public final class MatchMessages {

    private MatchMessages() {}

    /**
     * 짝이 지어져 판이 만들어졌다. 그 사람에게만 {@code /user/queue/match}로 보낸다.
     *
     * @param mySeat 이 사람의 자리
     * @param firstSeat 먼저 던지는 자리
     * @param mode 판의 종류. 빠른 대전은 {@code QUICK}, 친선전은 {@code FRIENDLY}
     * @param opponent 상대(마스코트가 없는 학교면 {@code mascot}이 null)
     */
    public record MatchFoundMessage(
            String type,
            String gameId,
            int mySeat,
            int firstSeat,
            GameMode mode,
            MatchView.Opponent opponent) {

        static MatchFoundMessage of(MatchFoundEvent event) {
            MatchView match = event.match();
            return new MatchFoundMessage(
                    "MATCH_FOUND",
                    match.gameId(),
                    match.mySeat(),
                    event.firstSeat(),
                    event.mode(),
                    match.opponent());
        }
    }
}
