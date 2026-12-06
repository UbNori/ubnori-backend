package com.ubnori.match;

import com.ubnori.game.state.ActiveGames;
import com.ubnori.game.state.GameMode;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.random.RandomGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 친선전 방. 방장이 방을 만들어 초대 코드를 받고, 손님이 그 코드로 들어오면 그 순간 판이 만들어진다(준비 확인 없음).
 *
 * <p>입장하는 길은 {@link RoomStore#join} 하나다. 방을 소비하는 순간 두 사람에게 "짝 확정 중" 표식이 쓰이고, 판이 만들어지거나 실패하면 이 서비스가
 * 표식을 지운다. 판 생성이 실패하면 방을 남은 유효 시간 그대로 되살려 방장은 아무것도 잃지 않는다. 판은 {@link GameSessionService#create}로만
 * 만든다({@link GameStarter}가 부른다).
 */
@Slf4j
@Service
public class RoomService {

    /** 코드가 이미 쓰이고 있을 때 다시 뽑는 최대 횟수. */
    private static final int CODE_ATTEMPTS = 5;

    /** 취소가 판이 만들어지기를 기다리는 최대 시간. */
    private static final Duration PAIRING_WAIT = Duration.ofSeconds(2);

    private final RoomStore rooms;
    private final RoomProperties properties;
    private final MatchQueue queue;
    private final GameSessionService games;
    private final ActiveGames activeGames;
    private final UserRepository users;
    private final GameStarter starter;
    private final Clock clock;
    private final RandomGenerator random;

    RoomService(
            RoomStore rooms,
            RoomProperties properties,
            MatchQueue queue,
            GameSessionService games,
            ActiveGames activeGames,
            UserRepository users,
            GameStarter starter,
            Clock clock,
            RandomGenerator random) {
        this.rooms = rooms;
        this.properties = properties;
        this.queue = queue;
        this.games = games;
        this.activeGames = activeGames;
        this.users = users;
        this.starter = starter;
        this.clock = clock;
        this.random = random;
    }

    /**
     * 방을 만들고 초대 코드를 돌려준다. 방장에게 이전 방이 있으면 지우고 새 코드로 바꾼다.
     *
     * @throws BusinessException 판에 있거나({@link RoomErrorCode#ROOM_ALREADY_IN_GAME}) 줄에 있을 때({@link
     *     RoomErrorCode#ROOM_IN_QUEUE})
     */
    public RoomStatus create(long hostId) {
        for (int attempt = 0; attempt < CODE_ATTEMPTS; attempt++) {
            String code = RoomCodes.generate(random, properties.codeLength());
            switch (rooms.create(hostId, code, clock.instant())) {
                case CREATED -> {
                    return RoomStatus.open(code, properties.ttl().toSeconds());
                }
                case IN_GAME -> throw new BusinessException(RoomErrorCode.ROOM_ALREADY_IN_GAME);
                case IN_QUEUE -> throw new BusinessException(RoomErrorCode.ROOM_IN_QUEUE);
                case CODE_TAKEN -> {
                    // 다른 코드로 다시 뽑는다.
                }
            }
        }
        throw new IllegalStateException("초대 코드를 정하지 못했다(" + CODE_ATTEMPTS + "번 모두 겹쳤다)");
    }

    /**
     * 코드로 방에 들어와 판을 시작한다. 거절되면 방은 그대로다. 판 생성이 실패하면 방을 되살리고 예외를 그대로 던진다.
     *
     * @param rawCode 사람이 입력한 코드. 대소문자·앞뒤 공백은 가다듬고, 형식이 틀리면 없는 코드와 같다
     * @return 손님이 본 판({@code MATCHED})
     */
    public RoomStatus join(long guestId, String rawCode) {
        String code =
                RoomCodes.normalize(rawCode, properties.codeLength())
                        .orElseThrow(() -> new BusinessException(RoomErrorCode.ROOM_NOT_FOUND));
        RoomStore.Room found =
                rooms.find(code)
                        .orElseThrow(() -> new BusinessException(RoomErrorCode.ROOM_NOT_FOUND));
        if (!hostIsActive(found.hostId())) {
            // 탈퇴·정지된 방장의 방은 남겨 두면 입장마다 실패한다. 지우고 없는 방으로 답한다.
            rooms.cancel(found.hostId());
            throw new BusinessException(RoomErrorCode.ROOM_NOT_FOUND);
        }
        RoomStore.Joined joined = rooms.join(code, guestId);
        switch (joined.status()) {
            case JOINED -> {
                // 아래에서 판을 만든다.
            }
            case NOT_FOUND -> throw new BusinessException(RoomErrorCode.ROOM_NOT_FOUND);
            case OWN_ROOM -> throw new BusinessException(RoomErrorCode.ROOM_OWN_ROOM);
            case IN_GAME -> throw new BusinessException(RoomErrorCode.ROOM_ALREADY_IN_GAME);
            case IN_QUEUE -> throw new BusinessException(RoomErrorCode.ROOM_IN_QUEUE);
            case HAS_ROOM -> throw new BusinessException(RoomErrorCode.ROOM_HAS_ROOM);
        }
        RoomStore.Room room = joined.room();
        GameStarter.Started started;
        try {
            started = starter.start(List.of(room.hostId(), guestId), GameMode.FRIENDLY);
        } catch (RuntimeException e) {
            log.warn("판을 만들지 못해 방을 되살린다: host={}, guest={}", room.hostId(), guestId, e);
            // 표식을 지키는 동안 되살린다. 표식이 먼저 사라지면 그 틈에 방장이 줄에 서거나 취소해도 되살아난 방과 어긋난다.
            try {
                if (!rooms.restore(room)) {
                    log.warn("방을 되살리지 못했다: host={}", room.hostId());
                }
            } finally {
                clearPending(room.hostId(), guestId);
            }
            throw e;
        }
        clearPending(room.hostId(), guestId);
        starter.announce(started);
        return RoomStatus.matched(started.eventFor(guestId).match());
    }

    /**
     * 방장이 방을 취소한다. 입장이 방금 방을 소비해 판을 만드는 중이면 끝날 때까지 잠깐 기다린 뒤 상태를 돌려주므로, 취소가 늦었다면 {@code MATCHED}로 알
     * 수 있다. 방이 없었어도 오류가 아니다.
     */
    public RoomStatus cancel(long hostId) {
        rooms.cancel(hostId);
        queue.awaitNotPending(hostId, PAIRING_WAIT);
        return status(hostId);
    }

    /**
     * 판이 있으면 {@code MATCHED}, 판을 만드는 중이면 코드 없는 {@code OPEN}, 방이 있으면 {@code OPEN}, 아니면 {@code NONE}.
     */
    public RoomStatus status(long userId) {
        var gameId = activeGames.find(userId);
        if (gameId.isPresent()) {
            try {
                GameSession session = games.get(gameId.get(), userId);
                return RoomStatus.matched(starter.viewOf(userId, session));
            } catch (BusinessException e) {
                // 조회하는 사이 판이 사라졌다. 아래에서 방을 본다.
            }
        }
        if (queue.isPending(userId)) {
            return RoomStatus.open(null, 0); // 짝이 확정돼 판을 만드는 중이다.
        }
        return rooms.findByHost(userId)
                .map(r -> RoomStatus.open(r.code(), Math.max(0, r.remaining().toSeconds())))
                .orElseGet(RoomStatus::none);
    }

    private boolean hostIsActive(long hostId) {
        return users.findById(hostId)
                .filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE)
                .isPresent();
    }

    /** 표식을 지운다. 지우지 못해도 판은 이미 있고 표식은 유효 시간이 지나면 저절로 사라지므로 경고만 남긴다. */
    private void clearPending(long... userIds) {
        try {
            queue.clearPending(userIds);
        } catch (RuntimeException e) {
            log.warn("짝 확정 표식을 지우지 못했다: {}", e.getClass().getName());
        }
    }
}
