package com.ubnori.ranking.dto;

import com.ubnori.game.record.dto.GameSchool;
import com.ubnori.ranking.PeriodKind;
import java.time.Instant;
import java.util.List;

/**
 * 학교 랭킹. 승률이 높은 학교가 위이고, 순위 자격에 못 미친 학교는 순위 없이 뒤에 온다.
 *
 * @param ranking 기록이 있는 모든 학교(자격 있는 순서, 그다음 자격 미달). 기록이 한 판도 없는 학교는 없다
 * @param me 내 학교의 항목. 학교가 없거나 내 학교에 기록이 없으면 null
 */
public record UniversityRankingResponse(Period period, List<Entry> ranking, Entry me) {

    /**
     * @param start 기간의 시작
     * @param end 기간의 끝. 이 순간은 포함하지 않는다
     * @param minGames 순위에 오르는 데 필요한 반영 판 수
     */
    public record Period(PeriodKind kind, Instant start, Instant end, int minGames) {}

    /**
     * @param rank 승률과 판 수가 모두 같으면 같은 순위이고 다음 순위는 건너뛴다(1, 2, 2, 4). 자격 미달이면 null
     * @param games 학교 기록에 반영한 판 수(승 + 패)
     * @param winRate 승 ÷ 판 수, 0.0~1.0, 소수 넷째 자리까지 반올림
     */
    public record Entry(
            Integer rank, GameSchool university, int wins, int losses, int games, double winRate) {}
}
