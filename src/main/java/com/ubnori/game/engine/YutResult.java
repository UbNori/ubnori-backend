package com.ubnori.game.engine;

/** 윷을 던진 결과. 이동 칸 수와 한 번 더 던지는지가 정해져 있다. */
public enum YutResult {
    /** 도: 1칸 */
    DO(1, false),
    /** 개: 2칸 */
    GAE(2, false),
    /** 걸: 3칸 */
    GEOL(3, false),
    /** 윷: 4칸, 한 번 더 던진다 */
    YUT(4, true),
    /** 모: 5칸, 한 번 더 던진다 */
    MO(5, true),
    /** 빽도: 뒤로 1칸 */
    BACK_DO(-1, false);

    private final int steps;
    private final boolean extraThrow;

    YutResult(int steps, boolean extraThrow) {
        this.steps = steps;
        this.extraThrow = extraThrow;
    }

    /** 앞으로 가는 칸 수. 빽도는 -1이다(뒤로는 {@link Board#back}으로 처리한다). */
    public int steps() {
        return steps;
    }

    /** 윷·모처럼 한 번 더 던지는 결과인지. */
    public boolean grantsExtraThrow() {
        return extraThrow;
    }

    public boolean isBack() {
        return this == BACK_DO;
    }
}
