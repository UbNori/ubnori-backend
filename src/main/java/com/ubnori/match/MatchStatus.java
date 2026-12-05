package com.ubnori.match;

/**
 * 한 회원의 매칭 상태. API 응답이 그대로 쓴다.
 *
 * @param status 줄에 없음 / 기다리는 중 / 짝이 지어져 판이 있음
 * @param waitedSeconds 기다린 시간(초). 기다리는 중일 때만 0보다 클 수 있다
 * @param match 판이 있을 때만. 선공({@code firstSeat})은 판이 진행된 뒤에는 알 수 없어 여기에 없다(첫 상태는 {@code SNAPSHOT}이
 *     준다)
 */
public record MatchStatus(State status, long waitedSeconds, MatchView match) {

    public enum State {
        NONE,
        WAITING,
        MATCHED
    }

    static MatchStatus none() {
        return new MatchStatus(State.NONE, 0, null);
    }

    static MatchStatus waiting(long waitedSeconds) {
        return new MatchStatus(State.WAITING, waitedSeconds, null);
    }

    static MatchStatus matched(MatchView match) {
        return new MatchStatus(State.MATCHED, 0, match);
    }
}
