package com.ubnori.game.engine;

/** 윷을 던지는 방법. 운영에서는 {@link RandomThrower}, 테스트에서는 정해진 결과를 돌려주는 구현을 쓴다. */
@FunctionalInterface
public interface Thrower {

    YutResult throwSticks();
}
