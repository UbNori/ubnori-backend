package com.ubnori.user;

import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** 관리자가 닉네임을 바꿀 때 붙이는 임시 닉네임. 가입 닉네임 규칙(2~12자)에 맞는다. */
public final class TemporaryNickname {

    private static final int RANGE = 1_000_000;
    private static final int ATTEMPTS = 20;

    private TemporaryNickname() {}

    /** {@code 이용자}와 숫자 6자리. {@code taken}이 이미 있다고 하면 다시 뽑는다. */
    public static String next(RandomGenerator random, Predicate<String> taken) {
        for (int i = 0; i < ATTEMPTS; i++) {
            String name = "이용자%06d".formatted(random.nextInt(RANGE));
            if (!taken.test(name)) {
                return name;
            }
        }
        throw new IllegalStateException("임시 닉네임을 정하지 못했다(" + ATTEMPTS + "번 모두 겹쳤다)");
    }
}
