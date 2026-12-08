package com.ubnori.ranking;

import com.ubnori.game.record.dto.GameSchool;
import com.ubnori.global.response.PageResponse;
import com.ubnori.ranking.dto.UserRankingResponse;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 개인 랭킹. 한 트랜잭션에서 읽어 목록과 순위가 같은 시점의 것이다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RankingService {

    private final RankingRepository ranking;
    private final UserRepository users;

    /**
     * @param schoolOnly 조회한 회원의 학교 안에서만 본다. 학교가 없는 계정이면 빈 목록이다
     */
    public UserRankingResponse users(long userId, boolean schoolOnly, int page, int size) {
        User me = users.findById(userId).orElseThrow();
        if (schoolOnly && me.getUniversity() == null) {
            return new UserRankingResponse(
                    new PageResponse<>(List.of(), page, size, 0, 0), position(me, null));
        }
        Long universityId = schoolOnly ? me.getUniversity().getId() : null;
        Page<User> found = ranking.findRanked(universityId, PageRequest.of(page, size));
        PageResponse<UserRankingResponse.Entry> entries =
                new PageResponse<>(
                        entries(found, universityId),
                        found.getNumber(),
                        found.getSize(),
                        found.getTotalElements(),
                        found.getTotalPages());
        Long myRank = me.getRatedGames() == 0 ? null : rankOf(me.getMmr(), universityId);
        return new UserRankingResponse(entries, position(me, myRank));
    }

    private List<UserRankingResponse.Entry> entries(Page<User> found, Long universityId) {
        List<User> members = found.getContent();
        List<UserRankingResponse.Entry> entries = new ArrayList<>(members.size());
        long rank = 0;
        for (int i = 0; i < members.size(); i += 1) {
            User member = members.get(i);
            if (i == 0) {
                // 페이지의 첫 줄은 앞 페이지와 동점일 수 있어 따로 센다.
                rank = rankOf(member.getMmr(), universityId);
            } else if (member.getMmr() != members.get(i - 1).getMmr()) {
                rank = found.getPageable().getOffset() + i + 1;
            }
            entries.add(
                    new UserRankingResponse.Entry(
                            rank,
                            member.getNickname(),
                            GameSchool.from(member.getUniversity()),
                            member.getMmr(),
                            member.getRatedGames()));
        }
        return entries;
    }

    private long rankOf(int mmr, Long universityId) {
        return ranking.countAbove(universityId, mmr) + 1;
    }

    private static UserRankingResponse.Me position(User me, Long rank) {
        return new UserRankingResponse.Me(rank, me.getMmr(), me.getRatedGames());
    }
}
