package com.ubnori.game.engine;

/**
 * 윷을 던졌을 때 각 결과가 나올 확률. 윷가락 4개가 각각 독립으로 평평한 면이 나올 확률 {@code p}에서 계산한다.
 *
 * <p>가락 하나는 뒷면에 표시가 있는 "빽도 가락"이다. 평평한 면이 0개면 모, 1개면 도(표시 가락이면 빽도), 2개면 개, 3개면 걸, 4개면 윷이다.
 */
public record ThrowOdds(
        double doOdds, double gae, double geol, double yut, double mo, double backDo) {

    /** 표준 확률: 가락마다 평평한 면과 둥근 면이 반반. */
    public static final double STANDARD_FLAT_PROBABILITY = 0.5;

    /**
     * @param flatProbability 가락 하나의 평평한 면이 나올 확률(0 초과 1 미만)
     */
    public static ThrowOdds of(double flatProbability) {
        requireValid(flatProbability);
        double p = flatProbability;
        double q = 1 - p;
        // 평평한 면이 1개인 경우 4가지 중 하나가 표시 가락(빽도), 나머지 셋이 도
        return new ThrowOdds(
                3 * p * Math.pow(q, 3),
                6 * p * p * q * q,
                4 * Math.pow(p, 3) * q,
                Math.pow(p, 4),
                Math.pow(q, 4),
                p * Math.pow(q, 3));
    }

    /** 확률로 쓸 수 있는 값인지 검사한다. 0이나 1이면 같은 결과만 나와 게임이 성립하지 않는다. */
    public static void requireValid(double flatProbability) {
        if (!(flatProbability > 0 && flatProbability < 1)) {
            throw new IllegalArgumentException(
                    "평평한 면이 나올 확률은 0보다 크고 1보다 작아야 한다: " + flatProbability);
        }
    }

    public double of(YutResult result) {
        return switch (result) {
            case DO -> doOdds;
            case GAE -> gae;
            case GEOL -> geol;
            case YUT -> yut;
            case MO -> mo;
            case BACK_DO -> backDo;
        };
    }
}
