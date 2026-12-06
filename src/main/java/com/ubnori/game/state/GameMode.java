package com.ubnori.game.state;

/**
 * 판의 종류. 판을 만들 때 정해 저장하고 바꾸지 않는다.
 *
 * <ul>
 *   <li>{@link #QUICK}: 빠른 대전. 랭킹(MMR·학교 점수)에 반영한다
 *   <li>{@link #FRIENDLY}: 친선전. 초대 코드로 만난 두 사람의 판이라 랭킹에 반영하지 않는다
 * </ul>
 *
 * <p>결과 저장·MMR·학교 점수에서 친선전을 빼는 일은 이 표시를 보고 그쪽에서 한다.
 */
public enum GameMode {
    QUICK,
    FRIENDLY;

    /** 이 종류의 판이 끝나면 랭킹에 반영하는가. */
    public boolean countsForRanking() {
        return this == QUICK;
    }
}
