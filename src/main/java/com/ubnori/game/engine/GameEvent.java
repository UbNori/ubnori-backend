package com.ubnori.game.engine;

import java.util.List;

/**
 * 게임에서 일어난 일. 한 번의 행동이 여러 일을 만들 수 있고, 일어난 순서대로 담긴다: 이동 → 잡기 → 학년 진급 → 게임 끝 또는 차례 넘김. 서버는 이것을 그대로 방
 * 전체에 알린다.
 */
public sealed interface GameEvent {

    /**
     * 윷을 던졌다.
     *
     * @param turn 던진 직후의 차례. 쓸 수 없어 버린 결과는 {@code turn.pending()}에 없다
     */
    record Thrown(int seat, YutResult result, Turn turn) implements GameEvent {}

    /**
     * 말(또는 업힌 묶음)이 움직였다.
     *
     * @param turn 이동(과 잡기 보너스)까지 반영한 차례
     */
    record Moved(int seat, MoveStep step, Turn turn) implements GameEvent {}

    /**
     * 상대 말을 잡았다(휴학 처리). 잡힌 말은 입학 대기로 돌아가고, 잡은 편은 추가 던지기를 한 번 얻는다.
     *
     * @param seat 잡은 편
     * @param capturedSeat 잡힌 편
     * @param pieceIds 잡힌 말 번호. 업혀 있었다면 모두
     */
    record Captured(int seat, int capturedSeat, List<Integer> pieceIds, int node)
            implements GameEvent {

        public Captured {
            pieceIds = List.copyOf(pieceIds);
        }
    }

    /**
     * 말 하나가 날아 학년이 올랐다. 업힌 말이 함께 날면 말마다 한 번씩 일어난다.
     *
     * @param finishedCount 지금까지 날아간 말 수(1~4). 4면 졸업이다
     */
    record GradeUp(int seat, int finishedCount) implements GameEvent {

        /** 처음은 1학년이고 말이 날 때마다 한 학년 오른다. 4학년이 마지막이며, 네 번째 말이 날면 4학년을 마치고 졸업한다. */
        public int grade() {
            return Math.min(finishedCount + 1, Side.PIECES);
        }

        public boolean graduated() {
            return finishedCount == Side.PIECES;
        }
    }

    /** 차례가 {@code seat}에게 넘어갔다. */
    record TurnChanged(int seat) implements GameEvent {}

    /**
     * 게임이 끝났다. 말 4개를 먼저 모두 낸 {@code winnerSeat}이 졸업(승리)했거나, 상대가 기권패 했다.
     *
     * @param reason 끝난 이유
     */
    record GameOver(int winnerSeat, Reason reason) implements GameEvent {

        /** 끝난 이유. */
        public enum Reason {
            /** 말 4개를 모두 내 졸업했다. */
            COMPLETED,
            /** 같은 자리가 연달아 시간 초과해 기권패 했다. */
            IDLE_FORFEIT,
            /** 연결이 끊긴 채 유예 시간이 지나 기권패 했다. */
            ABSENT_FORFEIT
        }
    }
}
