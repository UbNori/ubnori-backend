package com.ubnori.game.state;

/** 테스트가 끝나기 직전 같은 판을 Redis에 미리 넣는 도우미. 판 저장소가 이 패키지 전용이라 같은 패키지에 둔다. */
@FunctionalInterface
public interface GameSeeder {

    void seed(GameSession session);
}
