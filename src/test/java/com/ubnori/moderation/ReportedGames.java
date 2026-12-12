package com.ubnori.moderation;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.record.GamePlayerRecord;
import com.ubnori.game.record.GamePlayerRecordRepository;
import com.ubnori.game.record.GameRecord;
import com.ubnori.game.record.GameRecordRepository;
import com.ubnori.game.record.GameResult;
import com.ubnori.game.state.GameMode;
import java.time.LocalDateTime;
import java.util.UUID;

/** 신고 테스트용: 두 사람이 둔 끝난 판을 저장한다. */
public final class ReportedGames {

    private ReportedGames() {}

    /**
     * @return 판 번호(gameId). 첫 번째 회원이 이긴 판이다.
     */
    public static String finished(
            GameRecordRepository games,
            GamePlayerRecordRepository players,
            long winnerId,
            long loserId) {
        String key = UUID.randomUUID().toString();
        LocalDateTime ended = LocalDateTime.of(2026, 12, 12, 12, 0);
        GameRecord game =
                games.saveAndFlush(
                        GameRecord.builder()
                                .gameKey(key)
                                .mode(GameMode.QUICK)
                                .endReason(GameEvent.GameOver.Reason.COMPLETED)
                                .winnerUserId(winnerId)
                                .startedAt(ended.minusMinutes(5))
                                .endedAt(ended)
                                .build());
        long[] ids = {winnerId, loserId};
        for (int seat = 0; seat < ids.length; seat++) {
            players.saveAndFlush(
                    GamePlayerRecord.builder()
                            .gameId(game.getId())
                            .userId(ids[seat])
                            .seat(seat)
                            .finishedPieces(seat == 0 ? 4 : 1)
                            .result(seat == 0 ? GameResult.WIN : GameResult.LOSE)
                            .schoolCounted(false)
                            .build());
        }
        return key;
    }
}
