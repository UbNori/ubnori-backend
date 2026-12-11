package com.ubnori.game.record;

import com.ubnori.game.record.dto.GameDetailResponse;
import com.ubnori.game.record.dto.GameSchool;
import com.ubnori.game.record.dto.GameSummaryResponse;
import com.ubnori.game.state.GameErrorCode;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.response.PageResponse;
import com.ubnori.global.time.Times;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 끝난 판 조회. 판을 둔 두 사람만 볼 수 있고, 닉네임은 지금 것을, 학교는 저장해 둔 것을 쓴다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GameRecordQueryService {

    private final GameRecordRepository games;
    private final GamePlayerRecordRepository players;
    private final GameMoveRecordRepository moves;
    private final UserRepository users;
    private final UniversityRepository universities;

    /**
     * @throws BusinessException 없는 판, 아직 진행 중인 판, 남의 판은 모두 {@code GAME_NOT_FOUND}(판이 있는지 알려 주지 않는다)
     */
    public GameDetailResponse detail(String gameKey, long userId) {
        GameRecord game = games.findByGameKey(gameKey).orElseThrow(this::notFound);
        List<GamePlayerRecord> sides = players.findByGameIdInOrderBySeat(List.of(game.getId()));
        GamePlayerRecord me =
                sides.stream()
                        .filter(p -> p.getUserId() == userId)
                        .findFirst()
                        .orElseThrow(this::notFound);
        Names names = namesOf(sides);
        return new GameDetailResponse(
                game.getGameKey(),
                game.getMode(),
                game.getEndReason(),
                Times.toInstant(game.getStartedAt()),
                Times.toInstant(game.getEndedAt()),
                me.getSeat(),
                sides.stream()
                        .map(
                                p ->
                                        new GameDetailResponse.Player(
                                                p.getSeat(),
                                                names.nickname(p),
                                                names.school(p),
                                                p.getFinishedPieces(),
                                                p.getResult(),
                                                p.getMmrDelta(),
                                                p.isSchoolCounted()))
                        .toList(),
                moves.findByGameIdOrderBySeq(game.getId()).stream()
                        .map(
                                m ->
                                        new GameDetailResponse.Move(
                                                m.getSeq(),
                                                m.getSeat(),
                                                m.getType(),
                                                m.getThrowResult(),
                                                m.getPieceIds(),
                                                m.getFromNode(),
                                                m.getToNode(),
                                                m.isFinished(),
                                                m.getCapturedPieceIds(),
                                                m.isAuto(),
                                                Times.toInstant(m.getCreatedAt())))
                        .toList());
    }

    /** 내가 둔 판을 최근에 끝난 것부터. 한 페이지의 참가자·회원·학교는 각각 한 번에 읽는다. */
    public PageResponse<GameSummaryResponse> mine(long userId, int page, int size) {
        Page<GameRecord> found = games.findMine(userId, PageRequest.of(page, size));
        List<GamePlayerRecord> sides =
                players.findByGameIdInOrderBySeat(
                        found.getContent().stream().map(GameRecord::getId).toList());
        Map<Long, List<GamePlayerRecord>> byGame =
                sides.stream().collect(Collectors.groupingBy(GamePlayerRecord::getGameId));
        Names names = namesOf(sides);
        return PageResponse.of(
                found,
                game -> {
                    List<GamePlayerRecord> two = byGame.get(game.getId());
                    GamePlayerRecord me =
                            two.stream().filter(p -> p.getUserId() == userId).findFirst().get();
                    GamePlayerRecord other =
                            two.stream().filter(p -> p.getUserId() != userId).findFirst().get();
                    return new GameSummaryResponse(
                            game.getGameKey(),
                            game.getMode(),
                            me.getResult(),
                            game.getEndReason(),
                            me.getFinishedPieces(),
                            me.getMmrDelta(),
                            me.isSchoolCounted(),
                            new GameSummaryResponse.Opponent(
                                    names.nickname(other),
                                    names.school(other),
                                    other.getFinishedPieces()),
                            Times.toInstant(game.getEndedAt()));
                });
    }

    private Names namesOf(List<GamePlayerRecord> sides) {
        Map<Long, User> members =
                users.findAllById(sides.stream().map(GamePlayerRecord::getUserId).toList()).stream()
                        .collect(Collectors.toMap(User::getId, Function.identity()));
        Map<Long, University> schools =
                universities
                        .findAllById(
                                sides.stream()
                                        .map(GamePlayerRecord::getUniversityId)
                                        .filter(Objects::nonNull)
                                        .toList())
                        .stream()
                        .collect(Collectors.toMap(University::getId, Function.identity()));
        return new Names(members, schools);
    }

    private BusinessException notFound() {
        return new BusinessException(GameErrorCode.GAME_NOT_FOUND);
    }

    private record Names(Map<Long, User> members, Map<Long, University> schools) {

        String nickname(GamePlayerRecord player) {
            return members.get(player.getUserId()).getNickname();
        }

        GameSchool school(GamePlayerRecord player) {
            Long id = player.getUniversityId();
            return id == null ? null : GameSchool.from(schools.get(id));
        }
    }
}
