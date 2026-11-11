package com.ubnori.game.engine;

import java.security.SecureRandom;
import java.util.random.RandomGenerator;

/**
 * 난수로 윷가락 4개를 던진다. 클라이언트가 결과를 조작하지 못하도록 운영에서는 서버의 {@link SecureRandom}을 쓴다.
 *
 * <p>가락은 각각 {@code flatProbability}의 확률로 평평한 면이 나오고, 0번 가락이 뒷면에 표시가 있는 "빽도 가락"이다.
 */
public final class RandomThrower implements Thrower {

    private static final int STICKS = 4;

    private final RandomGenerator random;
    private final double flatProbability;

    public RandomThrower(RandomGenerator random, double flatProbability) {
        ThrowOdds.requireValid(flatProbability);
        this.random = random;
        this.flatProbability = flatProbability;
    }

    /** 서버 난수(SecureRandom)로 던진다. */
    public static RandomThrower secure(double flatProbability) {
        return new RandomThrower(new SecureRandom(), flatProbability);
    }

    @Override
    public YutResult throwSticks() {
        boolean[] flat = new boolean[STICKS];
        for (int stick = 0; stick < STICKS; stick += 1) {
            flat[stick] = random.nextDouble() < flatProbability;
        }
        return judge(flat);
    }

    /**
     * 가락 4개의 면으로 결과를 정한다. {@code flat[0]}이 빽도 가락이다.
     *
     * @param flat 가락마다 평평한 면이 위로 나왔는지
     */
    static YutResult judge(boolean[] flat) {
        if (flat.length != STICKS) {
            throw new IllegalArgumentException("윷가락은 4개다: " + flat.length);
        }
        int flatCount = 0;
        for (boolean f : flat) {
            if (f) {
                flatCount += 1;
            }
        }
        return switch (flatCount) {
            case 0 -> YutResult.MO;
            case 1 -> flat[0] ? YutResult.BACK_DO : YutResult.DO;
            case 2 -> YutResult.GAE;
            case 3 -> YutResult.GEOL;
            default -> YutResult.YUT;
        };
    }
}
