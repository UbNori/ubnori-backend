package com.ubnori.game.state;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Thrower;
import com.ubnori.game.engine.YutResult;
import com.ubnori.global.exception.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.BiFunction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 진행 중인 게임을 만들고, 읽고, 행동(던지기·이동)을 반영한다.
 *
 * <p>행동 하나는 다음 순서로 처리한다.
 *
 * <ol>
 *   <li>참가자인지 확인한다. 참가자가 아닌 사람은 잠금을 잡지 못한다.
 *   <li>게임을 잠근다({@link GameLock}).
 *   <li>잠금 안에서 상태를 <b>다시</b> 읽는다.
 *   <li>요청이 본 상태 번호({@code expectedSeq})가 지금 번호와 같은지 확인한다. 잠금은 요청을 줄 세울 뿐이라, 두 번 누른 요청은 차례로 둘 다 처리될
 *       수 있다. 번호를 대조해야 두 번째가 거절된다.
 *   <li>규칙 엔진에 넘기고, 아직 내 잠금일 때만 저장한다.
 * </ol>
 *
 * <p>거절된 요청은 아무것도 바꾸지 않는다. 상태 오류는 {@link BusinessException}({@link GameErrorCode}), 규칙 위반은 {@code
 * GameRuleException}으로 알려 준다.
 */
@Slf4j
@Service
public class GameSessionService {

    private final GameStateStore store;
    private final GameLock lock;
    private final Thrower thrower;
    private final Clock clock;
    private final GameTurnProperties turnProperties;
    private final GamePresenceProperties presenceProperties;

    GameSessionService(
            GameStateStore store,
            GameLock lock,
            Thrower thrower,
            Clock clock,
            GameTurnProperties turnProperties,
            GamePresenceProperties presenceProperties) {
        this.store = store;
        this.lock = lock;
        this.thrower = thrower;
        this.clock = clock;
        this.turnProperties = turnProperties;
        this.presenceProperties = presenceProperties;
    }

    /**
     * 새 게임을 만든다. 누가 대전하고 누가 먼저 할지는 부르는 쪽(매칭)이 정한다.
     *
     * @param playerIds 자리 순서대로의 서로 다른 두 회원 번호
     * @param firstSeat 먼저 던지는 자리(0 또는 1)
     */
    public GameSession create(List<Long> playerIds, int firstSeat) {
        Instant now = now();
        GameSession session =
                new GameSession(
                        UUID.randomUUID().toString(),
                        playerIds,
                        0,
                        Game.start(firstSeat),
                        now.plus(turnProperties.limit()),
                        List.of(0, 0),
                        null);
        // 두 사람 모두 아직 판에 들어오지 않았으므로 이탈 마감을 함께 올린다.
        if (!store.create(session, now.plus(presenceProperties.grace()))) {
            throw new IllegalStateException("이미 있는 게임 번호다: " + session.gameId());
        }
        return session;
    }

    /** 참가자에게 지금 상태를 돌려준다(처음 입장하거나 재접속했을 때). */
    public GameSession get(String gameId, long userId) {
        GameSession session = load(gameId);
        seatOf(session, userId);
        return session;
    }

    public Applied throwSticks(String gameId, long userId, long expectedSeq) {
        return apply(gameId, userId, expectedSeq, (game, seat) -> game.throwSticks(seat, thrower));
    }

    public Applied move(
            String gameId, long userId, long expectedSeq, YutResult result, int pieceId) {
        return apply(gameId, userId, expectedSeq, (game, seat) -> game.move(seat, result, pieceId));
    }

    private Applied apply(
            String gameId,
            long userId,
            long expectedSeq,
            BiFunction<Game, Integer, Game.Update> action) {
        get(gameId, userId);
        String token =
                lock.acquire(gameId)
                        .orElseThrow(() -> new BusinessException(GameErrorCode.GAME_BUSY));
        try {
            GameSession session = load(gameId);
            int seat = seatOf(session, userId);
            if (session.seq() != expectedSeq) {
                throw new BusinessException(GameErrorCode.GAME_STATE_STALE);
            }
            Game.Update update = action.apply(session.game(), seat);
            GameSession next = reflect(session, update, resetStreak(session, seat));
            if (!store.saveIfLocked(next, token)) {
                log.warn("잠금이 만료돼 게임 행동을 저장하지 않았다. gameId={} seq={}", gameId, expectedSeq);
                throw new BusinessException(GameErrorCode.GAME_BUSY);
            }
            return new Applied(next, update.events());
        } finally {
            releaseQuietly(gameId, token);
        }
    }

    /** 저장 형식이 밀리초까지만 담으므로 시각을 밀리초로 자른다(저장했다 읽은 값이 메모리의 값과 같아야 한다). */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    /** 그 자리 사람이 직접 행동했다: 그 자리의 연속 시간 초과만 0으로 되돌린다. */
    private static List<Integer> resetStreak(GameSession session, int seat) {
        List<Integer> streaks = new ArrayList<>(session.timeoutStreaks());
        streaks.set(seat, 0);
        return streaks;
    }

    /** 엔진이 낸 결과를 다음 상태로 옮긴다. 끝났으면 마감 없이 끝난 이유를 남기고, 아니면 지금부터 새로 마감을 센다. */
    private GameSession reflect(GameSession session, Game.Update update, List<Integer> streaks) {
        GameEvent.GameOver.Reason endReason =
                update.events().stream()
                        .filter(GameEvent.GameOver.class::isInstance)
                        .map(e -> ((GameEvent.GameOver) e).reason())
                        .findFirst()
                        .orElse(null);
        Instant deadline = update.game().isOver() ? null : now().plus(turnProperties.limit());
        return session.next(update.game(), deadline, streaks, endReason);
    }

    /** 잠금을 풀지 못해도 이미 저장한 행동은 성공이다. 남은 잠금은 만료 시간이 지나면 풀린다. */
    private void releaseQuietly(String gameId, String token) {
        try {
            lock.release(gameId, token);
        } catch (RuntimeException e) {
            log.warn("게임 잠금을 풀지 못했다. 만료되면 풀린다. gameId={}", gameId, e);
        }
    }

    private GameSession load(String gameId) {
        return store.find(gameId)
                .orElseThrow(() -> new BusinessException(GameErrorCode.GAME_NOT_FOUND));
    }

    private static int seatOf(GameSession session, long userId) {
        OptionalInt seat = session.seatOf(userId);
        if (seat.isEmpty()) {
            throw new BusinessException(GameErrorCode.NOT_GAME_PLAYER);
        }
        return seat.getAsInt();
    }

    /**
     * 반영한 행동의 결과.
     *
     * @param session 행동 뒤의 상태. {@code seq}가 1 늘었다
     * @param events 이번 행동으로 일어난 일(일어난 순서대로). 방 전체에 알린다
     */
    public record Applied(GameSession session, List<GameEvent> events) {

        public Applied {
            events = List.copyOf(events);
        }
    }
}
