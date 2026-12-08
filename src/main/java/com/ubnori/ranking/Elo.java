package com.ubnori.ranking;

/** 개인 MMR의 증감(Elo). 이긴 쪽이 얻은 만큼 진 쪽이 잃어 두 사람의 합은 그대로다. */
public final class Elo {

    /** 한 판에 움직일 수 있는 최대 점수. */
    private static final int K = 32;

    private Elo() {}

    /**
     * @return 이긴 쪽이 얻고 진 쪽이 잃는 점수(0~32). 이길 것이 뻔한 상대를 이기면 0일 수 있다
     */
    public static int delta(int winnerMmr, int loserMmr) {
        double expected = 1 / (1 + Math.pow(10, (loserMmr - winnerMmr) / 400.0));
        return (int) Math.round(K * (1 - expected));
    }
}
