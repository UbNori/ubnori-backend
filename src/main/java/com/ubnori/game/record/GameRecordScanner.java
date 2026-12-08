package com.ubnori.game.record;

import com.ubnori.game.state.FinishedGame;
import com.ubnori.game.state.FinishedGames;
import com.ubnori.game.state.GameRecordProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 저장기. 저장 대기 목록({@link FinishedGames})에서 끝난 판을 꺼내 DB에 넣는다.
 *
 * <p>모든 서버가 돈다. 서버 둘이 같은 판을 집으면 DB의 유일 키가 하나를 거절하고, 거절된 쪽은 이미 저장됐음을 확인해 정리만 한다.
 */
@Slf4j
@Component
public class GameRecordScanner {

    /** 한 번에 처리하는 판 수. */
    static final int BATCH = 50;

    private final FinishedGames finishedGames;
    private final GameRecorder recorder;
    private final GameRecordRepository games;
    private final GameRecordProperties properties;
    private final Clock clock;

    GameRecordScanner(
            FinishedGames finishedGames,
            GameRecorder recorder,
            GameRecordRepository games,
            GameRecordProperties properties,
            Clock clock) {
        this.finishedGames = finishedGames;
        this.recorder = recorder;
        this.games = games;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(
            scheduler = "gameRecordScheduler",
            initialDelayString = "${ubnori.game.record.scan-interval:500ms}",
            fixedDelayString = "${ubnori.game.record.scan-interval:500ms}")
    public void scan() {
        try {
            saveOnce();
        } catch (RuntimeException e) {
            // 예약 실행이 예외로 멈추지 않게 한다(다음 주기에 다시 한다). Redis 오류 등.
            log.warn("끝난 판 저장 검사에 실패했다. 다음 주기에 다시 한다.", e);
        }
    }

    /**
     * 시도할 때가 된 판을 한 번 훑는다.
     *
     * @return 목록에서 정리한 판 수. 실패해 미룬 판은 세지 않는다
     */
    public int saveOnce() {
        int done = 0;
        for (String gameId : finishedGames.due(clock.instant(), BATCH)) {
            if (saveOne(gameId)) {
                done += 1;
            }
        }
        return done;
    }

    private boolean saveOne(String gameId) {
        try {
            Optional<FinishedGame> found = finishedGames.find(gameId);
            if (found.isEmpty()) {
                log.error("저장하기 전에 판의 상태가 사라졌다. 이 판의 기록은 남지 않는다. gameId={}", gameId);
                finishedGames.drop(gameId);
                return true;
            }
            recorder.save(found.get());
            finishedGames.markSaved(gameId);
            return true;
        } catch (RuntimeException e) {
            if (alreadySaved(gameId)) {
                finishedGames.markSaved(gameId);
                return true;
            }
            // 미루는 기준은 실패한 지금이다. DB를 오래 기다린 뒤라면 훑기 시작한 시각은 이미 한참 전이다.
            Instant next = clock.instant().plus(properties.retryDelay());
            log.warn("끝난 판을 저장하지 못했다. 나중에 다시 한다. gameId={}", gameId, e);
            finishedGames.postpone(gameId, next);
            return false;
        }
    }

    private boolean alreadySaved(String gameId) {
        try {
            return games.existsByGameKey(gameId);
        } catch (RuntimeException e) {
            log.debug("저장 여부를 확인하지 못했다. gameId={}", gameId, e);
            return false;
        }
    }
}
