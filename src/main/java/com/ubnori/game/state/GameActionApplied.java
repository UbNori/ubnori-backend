package com.ubnori.game.state;

/**
 * 게임 행동(사람의 던지기·이동, 서버의 자동 행동, 기권)이 저장된 직후 <b>그 판의 잠금을 쥔 채</b> 내보내는 스프링 이벤트. 방송은 이 이벤트를 받아 한다. 잠금
 * 안에서 알려야 같은 판의 방송이 상태 번호 순서대로 나간다.
 *
 * @param auto 서버가 대신 한 행동(시간 초과 자동 진행, 기권)이면 {@code true}
 */
public record GameActionApplied(String gameId, GameSessionService.Applied applied, boolean auto) {}
