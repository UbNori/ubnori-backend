package com.ubnori.match;

/**
 * 한 회원의 친선전 방 상태. API 응답이 그대로 쓴다(없는 필드는 응답에서 빠진다).
 *
 * @param status 방 없음 / 방이 열려 있음(또는 곧 판이 만들어짐) / 판이 있음
 * @param code 열려 있는 방의 초대 코드. 판을 만드는 중이면 없다
 * @param expiresInSeconds 방이 남은 시간(초). 판을 만드는 중이면 0
 * @param match 판이 있을 때만(빠른 대전의 {@code MATCHED}와 같은 모양)
 */
public record RoomStatus(State status, String code, Long expiresInSeconds, MatchView match) {

    public enum State {
        NONE,
        OPEN,
        MATCHED
    }

    static RoomStatus none() {
        return new RoomStatus(State.NONE, null, null, null);
    }

    static RoomStatus open(String code, long expiresInSeconds) {
        return new RoomStatus(State.OPEN, code, expiresInSeconds, null);
    }

    static RoomStatus matched(MatchView match) {
        return new RoomStatus(State.MATCHED, null, null, match);
    }
}
