package com.ubnori.ranking.dto;

import com.ubnori.game.record.dto.GameSchool;
import com.ubnori.global.response.PageResponse;

/**
 * 개인 랭킹 한 페이지와 조회한 회원의 위치.
 *
 * @param ranking MMR 높은 순
 * @param me 요청한 범위 안에서의 내 순위
 */
public record UserRankingResponse(PageResponse<Entry> ranking, Me me) {

    /**
     * @param rank 동점은 같은 순위이고 다음 순위는 건너뛴다(1, 2, 2, 4)
     * @param university 학교가 없으면 null
     * @param games MMR에 반영한 판 수
     */
    public record Entry(long rank, String nickname, GameSchool university, int mmr, int games) {}

    /**
     * @param rank 아직 랭킹 대상이 아니면(반영한 판이 없거나, 학교 없이 교내 랭킹을 보면) null
     */
    public record Me(Long rank, int mmr, int games) {}
}
