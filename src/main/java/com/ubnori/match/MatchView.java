package com.ubnori.match;

import com.ubnori.university.dto.MascotResponse;

/**
 * 짝이 지어진 판을 한 사람 쪽에서 본 모습. {@code MATCH_FOUND}와 상태 조회가 같이 쓴다.
 *
 * @param gameId 판 번호
 * @param mySeat 이 사람의 자리(0 또는 1)
 * @param opponent 상대
 */
public record MatchView(String gameId, int mySeat, Opponent opponent) {

    /** 상대. {@code mascot}은 학교에 마스코트가 아직 없으면 null이다. */
    public record Opponent(String nickname, School university, MascotResponse mascot) {}

    /** 상대의 학교. {@code symbolUrl}은 학교에 심볼이 없으면 null이다. */
    public record School(
            Long id, String name, String shortName, String primaryColor, String symbolUrl) {}
}
