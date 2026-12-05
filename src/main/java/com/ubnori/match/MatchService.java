package com.ubnori.match;

import com.ubnori.game.state.ActiveGames;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.university.Mascot;
import com.ubnori.university.MascotRepository;
import com.ubnori.university.University;
import com.ubnori.university.dto.MascotResponse;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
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

    private final MatchQueue queue;
    private final MatchProperties properties;
    private final GameSessionService games;
    private final ActiveGames activeGames;
    private final UserRepository users;
    private final MascotRepository mascots;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final RandomGenerator random;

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
        this.mascots = mascots;
        this.events = events;
        this.clock = clock;
        this.random = random;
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
        List<Long> players =
                random.nextBoolean()
                        ? List.of(b.userId(), a.userId())
                        : List.of(a.userId(), b.userId());
        int firstSeat = random.nextInt(2);
        GameSession session;
        MatchFoundEvent[] found;
        try {
            found = new MatchFoundEvent[2];
            Map<Long, User> byId = loadUsers(players);
            Map<Long, Mascot> mascotBySchool = loadMascots(byId);
            session = games.create(players, firstSeat);
            for (int seat = 0; seat < 2; seat++) {
                long me = players.get(seat);
                long other = players.get(1 - seat);
                found[seat] =
                        new MatchFoundEvent(
                                me,
                                new MatchView(
                                        session.gameId(),
                                        seat,
                                        opponentOf(byId.get(other), mascotBySchool)),
                                firstSeat);
            }
        } catch (RuntimeException e) {
            log.warn("판을 만들지 못해 두 사람을 줄에 되돌린다: {}, {}", a.userId(), b.userId(), e);
            queue.restore(a);
            queue.restore(b);
            return false;
        }
        for (MatchFoundEvent event : found) {
            try {
                events.publishEvent(event);
            } catch (RuntimeException e) {
                // 판은 이미 만들어졌다. 알림을 못 받아도 상태 조회로 같은 판을 찾을 수 있다.
                log.warn("MATCH_FOUND를 알리지 못했다: user={}", event.userId(), e);
            }
        }
        return true;
    }

    private Map<Long, User> loadUsers(List<Long> ids) {
        Map<Long, User> byId = new HashMap<>();
        users.findAllWithUniversityByIdIn(ids).forEach(u -> byId.put(u.getId(), u));
        if (byId.size() != ids.size()) {
            throw new IllegalStateException("회원을 찾지 못했다: " + ids);
        }
        return byId;
    }

    private Map<Long, Mascot> loadMascots(Map<Long, User> byId) {
        List<Long> schoolIds =
                byId.values().stream()
                        .map(User::getUniversity)
                        .filter(java.util.Objects::nonNull)
                        .map(University::getId)
                        .toList();
        Map<Long, Mascot> bySchool = new HashMap<>();
        // 학교당 마스코트가 여럿(스킨)이어도 가장 먼저 등록된 것을 기본으로 쓴다.
        mascots.findByUniversityIdInOrderByIdAsc(schoolIds)
                .forEach(m -> bySchool.putIfAbsent(m.getUniversity().getId(), m));
        return bySchool;
    }

    private static MatchView.Opponent opponentOf(User user, Map<Long, Mascot> mascotBySchool) {
        University school = user.getUniversity();
        Mascot mascot = school == null ? null : mascotBySchool.get(school.getId());
        return new MatchView.Opponent(
                user.getNickname(),
                school == null
                        ? null
                        : new MatchView.School(
                                school.getId(),
                                school.getName(),
                                school.getShortName(),
                                school.getPrimaryColor()),
                mascot == null ? null : MascotResponse.from(mascot));
    }
}
