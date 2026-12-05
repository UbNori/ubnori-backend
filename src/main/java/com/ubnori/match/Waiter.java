package com.ubnori.match;

import java.time.Instant;

/**
 * 매칭 줄에 선 사람.
 *
 * @param userId 회원 번호
 * @param universityId 학교 번호(같은 학교끼리는 기본적으로 짝이 되지 않는다)
 * @param mmr 줄에 설 때의 MMR
 * @param since 줄에 선 시각(범위가 넓어지는 기준이고, 오래 기다린 사람이 먼저 짝을 찾는다)
 */
public record Waiter(long userId, long universityId, int mmr, Instant since) {}
