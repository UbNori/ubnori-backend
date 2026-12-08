package com.ubnori.game.state;

import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.Thrower;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.global.exception.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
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
    private final GamePresence presence;
    private final DeadlineIndex index;
    private final ApplicationEventPublisher events;
    private final ActiveGames activeGames;

    GameSessionService(
            GameStateStore store,
            GameLock lock,
            Thrower thrower,
            Clock clock,
            GameTurnProperties turnProperties,
            GamePresenceProperties presenceProperties,
            GamePresence presence,
            DeadlineIndex index,
            ApplicationEventPublisher events,
            ActiveGames activeGames) {
        this.store = store;
        this.lock = lock;
        this.thrower = thrower;
        this.clock = clock;
        this.turnProperties = turnProperties;
        this.presenceProperties = presenceProperties;
        this.presence = presence;
        this.index = index;
        this.events = events;
        this.activeGames = activeGames;
    }

    /**
     * 새 게임을 만든다. 누가 대전하고 누가 먼저 할지는 부르는 쪽(매칭)이 정한다.
     *
     * @param playerIds 자리 순서대로의 서로 다른 두 회원 번호
     * @param firstSeat 먼저 던지는 자리(0 또는 1)
     */
    public GameSession create(List<Long> playerIds, int firstSeat) {
        return create(playerIds, firstSeat, GameMode.QUICK);
    }

    /**
     * 종류를 정해 새 게임을 만든다. 빠른 대전은 {@link GameMode#QUICK}, 친선전은 {@link GameMode#FRIENDLY}다.
     *
     * @param mode 판의 종류. 저장되고 바뀌지 않는다
     */
    public GameSession create(List<Long> playerIds, int firstSeat, GameMode mode) {
        Instant now = now();
        GameSession session =
                new GameSession(
                        UUID.randomUUID().toString(),
                        playerIds,
                        0,
                        Game.start(firstSeat),
                        now.plus(turnProperties.limit()),
                        List.of(0, 0),
                        null,
                        mode);
        // 두 사람 모두 아직 판에 들어오지 않았으므로 이탈 마감을 함께 올린다.
        if (!store.create(session, now.plus(presenceProperties.grace()), GameLogEntry.start(now))) {
            throw new IllegalStateException("이미 있는 게임 번호다: " + session.gameId());
        }
        activeGames.set(session.gameId(), playerIds);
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
        return underLock(
                gameId,
                token -> {
                    GameSession session = load(gameId);
                    int seat = seatOf(session, userId);
                    if (session.seq() != expectedSeq) {
                        throw new BusinessException(GameErrorCode.GAME_STATE_STALE);
                    }
                    Game.Update update = action.apply(session.game(), seat);
                    Instant at = now();
                    GameSession next = reflect(session, update, resetStreak(session, seat), at);
                    return commit(next, update, token, false, at);
                });
    }

    /**
     * 차례 마감과 허용 시간이 지난 판에서 서버가 대신 행동한다. 던지기 단계면 던지고, 이동 단계면 {@link Game#suggestMove}로 고른다. 그 자리의 연속
     * 시간 초과가 {@code maxTimeouts}에 닿으면 대신 행동하지 않고 기권패 시킨다.
     *
     * <p>색인은 힌트라서 잠금 안에서 상태를 다시 읽어 확인한다. 끝났거나 없는 판이면 {@code TURN} 항목을 지우고, 마감이 아직 안 지났으면(그사이 누가
     * 행동했다) 항목의 점수만 바로잡는다.
     *
     * @return 행동했으면 그 결과. 할 일이 없었으면 비어 있다
     * @throws BusinessException 잠금을 못 잡으면 {@code GAME_BUSY}(호출한 쪽이 다음에 다시 한다)
     */
    public Optional<Applied> runTurnTimeout(String gameId, Instant now) {
        String turnMember = DeadlineIndex.turnMember(gameId);
        return underLock(
                gameId,
                token -> {
                    Optional<GameSession> found = store.find(gameId);
                    if (found.isEmpty()
                            || found.get().game().isOver()
                            || found.get().turnDeadline() == null) {
                        index.remove(turnMember);
                        return Optional.empty();
                    }
                    GameSession session = found.get();
                    Instant actAt = session.turnDeadline().plus(turnProperties.slack());
                    if (now.isBefore(actAt)) {
                        index.postpone(turnMember, actAt);
                        return Optional.empty();
                    }
                    Game game = session.game();
                    int seat = game.currentSeat();
                    List<Integer> streaks = new ArrayList<>(session.timeoutStreaks());
                    streaks.set(seat, streaks.get(seat) + 1);
                    Game.Update update;
                    if (streaks.get(seat) >= turnProperties.maxTimeouts()) {
                        update = game.forfeit(seat, GameEvent.GameOver.Reason.IDLE_FORFEIT);
                    } else if (game.turn().phase() == Turn.Phase.THROW) {
                        update = game.throwSticks(seat, thrower);
                    } else {
                        Game.MoveChoice choice = game.suggestMove();
                        update = game.move(seat, choice.result(), choice.pieceId());
                    }
                    Instant at = now.truncatedTo(ChronoUnit.MILLIS);
                    GameSession next = reflect(session, update, streaks, at);
                    return Optional.of(commit(next, update, token, true, at));
                });
    }

    /**
     * 연결이 모두 끊긴 채 이탈 마감이 닿은 자리를 기권패 시킨다. 잠금 안에서 접속을 <b>다시</b> 확인해 돌아왔으면 항목만 지운다. 두 자리가 모두 접속 중이 아니면
     * 이탈 마감이 빠른 쪽(같으면 작은 자리)이 진다. 어느 항목으로 불려도 결과가 같아야 서버 둘이 다른 항목을 동시에 집어도 같은 쪽이 진다.
     *
     * @return 기권패를 시켰으면 그 결과. 할 일이 없었으면 비어 있다
     * @throws BusinessException 잠금을 못 잡으면 {@code GAME_BUSY}
     */
    public Optional<Applied> runAbsence(String gameId, int seat, Instant now) {
        return underLock(
                gameId,
                token -> {
                    Optional<GameSession> found = store.find(gameId);
                    if (found.isEmpty() || found.get().game().isOver()) {
                        for (int s = 0; s < Game.SEATS; s += 1) {
                            index.remove(DeadlineIndex.absentMember(gameId, s));
                        }
                        return Optional.empty();
                    }
                    GameSession session = found.get();
                    // 검사기가 항목을 집은 뒤 그 사람이 돌아왔다 다시 끊겨 새 유예가 시작됐을 수 있다. 지금 마감이 안 닿았으면 건드리지 않는다.
                    Optional<Instant> due = index.dueOf(DeadlineIndex.absentMember(gameId, seat));
                    if (due.isEmpty() || due.get().isAfter(now)) {
                        return Optional.empty();
                    }
                    if (presence.isPresent(gameId, session.playerIds().get(seat))) {
                        index.remove(DeadlineIndex.absentMember(gameId, seat));
                        return Optional.empty();
                    }
                    int loser = loserAmongAbsent(session, seat);
                    Game.Update update =
                            session.game().forfeit(loser, GameEvent.GameOver.Reason.ABSENT_FORFEIT);
                    Instant at = now.truncatedTo(ChronoUnit.MILLIS);
                    GameSession next = reflect(session, update, session.timeoutStreaks(), at);
                    return Optional.of(commit(next, update, token, true, at));
                });
    }

    /** 불린 자리가 접속 중이 아닐 때, 상대 자리도 접속 중이 아니면 이탈 마감이 더 이른 쪽(같으면 작은 자리)을 진 쪽으로 정한다. */
    private int loserAmongAbsent(GameSession session, int seat) {
        int other = 1 - seat;
        String gameId = session.gameId();
        if (presence.isPresent(gameId, session.playerIds().get(other))) {
            return seat;
        }
        Optional<Instant> mine = index.dueOf(DeadlineIndex.absentMember(gameId, seat));
        Optional<Instant> theirs = index.dueOf(DeadlineIndex.absentMember(gameId, other));
        if (mine.isEmpty() || theirs.isEmpty()) {
            return seat;
        }
        int order = mine.get().compareTo(theirs.get());
        if (order == 0) {
            return Math.min(seat, other);
        }
        return order < 0 ? seat : other;
    }

    /** 게임 하나를 잠그고 일을 한 뒤 푼다. 못 잠그면 {@code GAME_BUSY}. */
    private <T> T underLock(String gameId, Function<String, T> work) {
        String token =
                lock.acquire(gameId)
                        .orElseThrow(() -> new BusinessException(GameErrorCode.GAME_BUSY));
        try {
            return work.apply(token);
        } finally {
            releaseQuietly(gameId, token);
        }
    }

    /**
     * 아직 내 잠금일 때만 저장하고, 저장했으면 <b>잠금을 풀기 전에</b> 알린다. 잠금 안에서 알려야 같은 판의 알림이 상태 번호 순서대로 나간다. 알리는 쪽이
     * 실패해도 이미 저장된 행동은 성공이다.
     */
    private Applied commit(
            GameSession next, Game.Update update, String token, boolean auto, Instant at) {
        GameLogEntry entry = GameLogEntry.of(next.seq(), auto, at, update.events());
        if (!store.saveIfLocked(next, token, entry)) {
            log.warn("잠금이 만료돼 게임 행동을 저장하지 않았다. gameId={} seq={}", next.gameId(), next.seq() - 1);
            throw new BusinessException(GameErrorCode.GAME_BUSY);
        }
        Applied applied = new Applied(next, update.events());
        try {
            events.publishEvent(new GameActionApplied(next.gameId(), applied, auto));
        } catch (RuntimeException e) {
            log.warn("게임 행동을 알리지 못했다. gameId={} seq={}", next.gameId(), next.seq(), e);
        }
        return applied;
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
    private GameSession reflect(
            GameSession session, Game.Update update, List<Integer> streaks, Instant now) {
        GameEvent.GameOver.Reason endReason =
                update.events().stream()
                        .filter(GameEvent.GameOver.class::isInstance)
                        .map(e -> ((GameEvent.GameOver) e).reason())
                        .findFirst()
                        .orElse(null);
        Instant deadline = update.game().isOver() ? null : now.plus(turnProperties.limit());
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
