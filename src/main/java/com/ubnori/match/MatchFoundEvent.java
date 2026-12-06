package com.ubnori.match;

import com.ubnori.game.state.GameMode;

/**
 * 짝이 지어져 판이 만들어졌다. 사람마다 한 번씩 낸다.
 *
 * @param userId 알릴 회원
 * @param match 그 회원이 본 판
 * @param firstSeat 먼저 던지는 자리(두 회원에게 같은 값)
 * @param mode 판의 종류(빠른 대전 또는 친선전)
 */
public record MatchFoundEvent(long userId, MatchView match, int firstSeat, GameMode mode) {}
