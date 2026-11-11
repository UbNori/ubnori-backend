package com.ubnori.game.engine;

/** 말의 상태. */
public enum PieceState {
    /** 입학 대기: 아직 판에 오르지 않았거나 잡히거나 빽도로 돌아온 말 */
    WAITING,
    /** 판 위(칸 1~28) */
    ON_BOARD,
    /** 날기(졸업 완주): 판을 떠났다 */
    FINISHED
}
