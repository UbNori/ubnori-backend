package com.ubnori.match;

import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.university.Mascot;
import com.ubnori.university.MascotRepository;
import com.ubnori.university.University;
import com.ubnori.university.dto.MascotResponse;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.random.RandomGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 두 사람이 정해졌을 때 판을 시작한다: 자리 순서와 선공을 무작위로 정하고, 상대 정보를 읽고, 판을 만들고, 두 사람에게 보낼 {@code MATCH_FOUND}를 만든다.
 * 빠른 대전(짝지기)과 친선전(방 입장)이 같이 쓴다.
 *
 * <p>판은 {@link GameSessionService#create}로만 만든다. 이 객체는 상태가 없다. 판 만들기와 알림을 나눈 것은 호출하는 쪽이 둘 사이에 정리할
 * 일(표식 지우기 등)이 있고, 알림이 실패해도 판은 이미 있기 때문이다.
 */
@Slf4j
@Component
class GameStarter {

    private final GameSessionService games;
    private final UserRepository users;
    private final MascotRepository mascots;
    private final ApplicationEventPublisher events;
    private final RandomGenerator random;

    GameStarter(
            GameSessionService games,
            UserRepository users,
            MascotRepository mascots,
            ApplicationEventPublisher events,
            RandomGenerator random) {
        this.games = games;
        this.users = users;
        this.mascots = mascots;
        this.events = events;
        this.random = random;
    }

    /**
     * 만든 판과 두 사람에게 보낼 알림.
     *
     * @param events 두 사람 몫(자리 순서). 사람으로 찾을 때는 {@link #eventFor}를 쓴다
     */
    record Started(GameSession session, List<MatchFoundEvent> events) {

        MatchFoundEvent eventFor(long userId) {
            return events.stream()
                    .filter(e -> e.userId() == userId)
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("알림이 없는 회원: " + userId));
        }
    }

    /**
     * 판을 만든다. 실패하면 예외를 던지고, 이때 판은 만들어지지 않았다(회원을 읽는 데서 실패하면 {@link GameSessionService#create}까지 가지
     * 않는다). 알림은 보내지 않는다 — {@link #announce}로 따로 보낸다.
     *
     * @param userIds 서로 다른 두 회원 번호
     */
    Started start(List<Long> userIds, GameMode mode) {
        List<Long> players =
                random.nextBoolean()
                        ? List.of(userIds.get(1), userIds.get(0))
                        : List.of(userIds.get(0), userIds.get(1));
        int firstSeat = random.nextInt(2);
        Map<Long, User> byId = loadUsers(players);
        Map<Long, Mascot> mascotBySchool = loadMascots(byId);
        GameSession session = games.create(players, firstSeat, mode);
        MatchFoundEvent[] found = new MatchFoundEvent[2];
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
                            firstSeat,
                            mode);
        }
        return new Started(session, List.of(found));
    }

    /** 알림을 낸다. 판은 이미 만들어졌으므로 못 보내도 경고만 남긴다(상태 조회로 같은 판을 찾을 수 있다). */
    void announce(Started started) {
        for (MatchFoundEvent event : started.events()) {
            try {
                events.publishEvent(event);
            } catch (RuntimeException e) {
                log.warn("MATCH_FOUND를 알리지 못했다: user={}", event.userId(), e);
            }
        }
    }

    /** 이 회원이 본 판(상태 조회용). 선공은 판이 진행된 뒤에는 알 수 없어 담지 않는다. */
    MatchView viewOf(long me, GameSession session) {
        int seat = session.seatOf(me).orElseThrow();
        long other = session.playerIds().get(1 - seat);
        Map<Long, User> byId = loadUsers(List.of(other));
        return new MatchView(
                session.gameId(), seat, opponentOf(byId.get(other), loadMascots(byId)));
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
                        .filter(Objects::nonNull)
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
                                school.getPrimaryColor(),
                                school.symbolUrl()),
                mascot == null ? null : MascotResponse.from(mascot));
    }
}
