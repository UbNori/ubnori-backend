package com.ubnori.match;

import com.ubnori.game.state.ActiveGames;
import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.university.MascotRepository;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 빠른 대전 매칭. 줄을 읽어 짝을 짓고, 판을 만들고, 두 사람에게 알린다.
 *
 * <p>짝을 확정하는 길은 {@link MatchQueue#claim} 하나다. 가져간 뒤 판을 만들다 실패하면 두 사람을 <b>원래 {@code since}로</b> 줄에
 * 되돌려 사라지는 사람이 없게 한다. 판은 {@link GameSessionService#create}로만 만든다.
 */
@Slf4j
@Service
public class MatchService {

    /** 취소가 판이 만들어지기를 기다리는 최대 시간. */
    private static final Duration PAIRING_WAIT = Duration.ofSeconds(2);

    private final MatchQueue queue;
    private final MatchProperties properties;
    private final GameSessionService games;
    private final ActiveGames activeGames;
    private final UserRepository users;
    private final GameStarter starter;
    private final Clock clock;

    MatchService(
            MatchQueue queue,
            MatchProperties properties,
            GameSessionService games,
            ActiveGames activeGames,
            UserRepository users,
            MascotRepository mascots,
            ApplicationEventPublisher events,
            Clock clock,
            RandomGenerator random) {
        this.queue = queue;
        this.properties = properties;
        this.games = games;
        this.activeGames = activeGames;
        this.users = users;
        this.starter = new GameStarter(games, users, mascots, events, random);
        this.clock = clock;
    }

    /**
     * 줄을 한 번 훑어 지을 수 있는 짝을 모두 짓는다. 여러 서버가 동시에 불러도 같은 사람이 두 판에 들어가지 않는다.
     *
     * @return 이번에 만든 판의 수
     */
    public int matchOnce() {
        Instant now = clock.instant();
        List<MatchPlanner.Pair> pairs =
                MatchPlanner.plan(queue.waiters(properties.scanLimit()), now, properties);
        int created = 0;
        for (MatchPlanner.Pair pair : pairs) {
            if (matchPair(pair.first(), pair.second())) {
                created++;
            }
        }
        return created;
    }

    private boolean matchPair(Waiter a, Waiter b) {
        if (!queue.claim(a.userId(), b.userId())) {
            return false; // 그사이 다른 서버가 가져갔거나 줄에서 빠졌다.
        }
        GameStarter.Started started;
        try {
            if (releaseInactive(a, b)) {
                return false;
            }
            started = starter.start(List.of(a.userId(), b.userId()), GameMode.QUICK);
        } catch (RuntimeException e) {
            log.warn("판을 만들지 못해 두 사람을 줄에 되돌린다: {}, {}", a.userId(), b.userId(), e);
            queue.clearPending(a.userId(), b.userId());
            queue.restore(a);
            queue.restore(b);
            return false;
        }
        finishPair(a, b);
        starter.announce(started);
        return true;
    }

    /**
     * 확정한 두 사람 가운데 지금 ACTIVE가 아닌 사람이 있으면 판을 만들지 않고, 그 사람은 버리고 상대만 줄에 되돌린다. 정지가 커밋되는 순간과 겹치면 정지한 회원이
     * 줄에 남을 수 있어({@link SuspensionListener}의 정리보다 늦게 들어온 경우), 판을 만들기 직전에 DB에서 다시 확인한다.
     *
     * @return 버린 사람이 있으면 true
     */
    private boolean releaseInactive(Waiter a, Waiter b) {
        Set<Long> active =
                users.findAllById(List.of(a.userId(), b.userId())).stream()
                        .filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE)
                        .map(User::getId)
                        .collect(Collectors.toSet());
        if (active.size() == 2) {
            return false;
        }
        queue.clearPending(a.userId(), b.userId());
        Stream.of(a, b).filter(waiter -> active.contains(waiter.userId())).forEach(queue::restore);
        return true;
    }

    /**
     * 판이 만들어졌다. 판을 만드는 사이 들어온 서기 요청이 되살린 항목이 있으면 지우고(그 사람은 이제 판에 있다), "짝 확정 중" 표식을 끝낸다. 정리가 실패해도 판은
     * 이미 있으므로 경고만 남긴다(표식은 유효 시간이 지나면 저절로 사라진다).
     */
    private void finishPair(Waiter a, Waiter b) {
        try {
            queue.leave(a.userId());
            queue.leave(b.userId());
            queue.clearPending(a.userId(), b.userId());
        } catch (RuntimeException e) {
            log.warn("짝 확정 뒤 정리에 실패했다: {}, {}", a.userId(), b.userId(), e);
        }
    }

    /**
     * 줄에 선다. 이미 서 있으면 아무것도 바꾸지 않고 지금 상태를 돌려준다. 이어서 짝을 한 번 찾아 보되, 그 실패가 요청을 실패시키지는 않는다(검사기가 곧 다시
     * 찾는다).
     *
     * @throws BusinessException 이미 진행 중인 판이 있을 때({@link MatchErrorCode#MATCH_ALREADY_IN_GAME})
     */
    public MatchStatus enqueue(long userId) {
        if (activeGames.find(userId).isPresent()) {
            throw new BusinessException(MatchErrorCode.MATCH_ALREADY_IN_GAME);
        }
        User user =
                users.findAllWithUniversityByIdIn(List.of(userId)).stream()
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("회원을 찾지 못했다: " + userId));
        if (user.getUniversity() == null) {
            throw new IllegalStateException("학교가 없는 회원은 줄에 설 수 없다: " + userId);
        }
        boolean stood =
                queue.enqueue(
                                new Waiter(
                                        userId,
                                        user.getUniversity().getId(),
                                        user.getMmr(),
                                        clock.instant()))
                        .isPresent();
        if (!stood) {
            // 판에 있거나 판이 만들어지는 중이거나 만들어 둔 친선전 방이 있다.
            throw new BusinessException(
                    queue.hasRoom(userId)
                            ? MatchErrorCode.MATCH_HAS_ROOM
                            : MatchErrorCode.MATCH_ALREADY_IN_GAME);
        }
        try {
            matchOnce();
        } catch (RuntimeException e) {
            log.warn("줄에 선 직후 짝을 찾지 못했다. 검사기가 다시 찾는다: user={}", userId, e);
        }
        return status(userId);
    }

    /** 줄에서 나온다. 나온 뒤의 상태를 돌려주므로, 이미 짝이 지어졌다면 {@code MATCHED}다. */
    public MatchStatus cancel(long userId) {
        queue.leave(userId);
        queue.awaitNotPending(userId, PAIRING_WAIT);
        return status(userId);
    }

    public MatchStatus status(long userId) {
        var gameId = activeGames.find(userId);
        if (gameId.isPresent()) {
            try {
                GameSession session = games.get(gameId.get(), userId);
                return MatchStatus.matched(starter.viewOf(userId, session));
            } catch (BusinessException e) {
                // 조회하는 사이 판이 사라졌다. 줄에 있는지 아래에서 본다.
            }
        }
        if (queue.isPending(userId)) {
            return MatchStatus.waiting(0); // 짝이 확정돼 판을 만드는 중이다.
        }
        return queue.find(userId)
                .map(w -> MatchStatus.waiting(waitedSeconds(w)))
                .orElseGet(MatchStatus::none);
    }

    /** 연결을 들고 있는 서버가 주기로 부른다. 줄에 있는 항목만 유효 시간을 늘리고 없으면 되살리지 않는다. */
    public void keepAlive(long userId) {
        queue.refresh(userId);
    }

    /** 이 회원의 마지막 연결이 끊겼다. 줄에서 뺀다. */
    public void disconnected(long userId) {
        queue.leave(userId);
    }

    private long waitedSeconds(Waiter waiter) {
        return Math.max(0, Duration.between(waiter.since(), clock.instant()).toSeconds());
    }
}
