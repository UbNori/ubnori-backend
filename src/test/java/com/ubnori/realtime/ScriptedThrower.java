package com.ubnori.realtime;

import com.ubnori.game.engine.Thrower;
import com.ubnori.game.engine.YutResult;
import java.util.ArrayDeque;
import java.util.Queue;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 테스트가 던지기 결과를 미리 정해 주는 {@link Thrower}. 정해 둔 결과가 떨어지면 실패한다(예상 밖의 던지기를 숨기지 않는다). */
public class ScriptedThrower implements Thrower {

    private final Queue<YutResult> script = new ArrayDeque<>();

    /** 다음에 던져질 결과들을 이어서 정한다. */
    public synchronized void script(YutResult... results) {
        script.addAll(java.util.List.of(results));
    }

    public synchronized void clear() {
        script.clear();
    }

    @Override
    public synchronized YutResult throwSticks() {
        YutResult next = script.poll();
        if (next == null) {
            throw new IllegalStateException("정해 둔 던지기 결과가 없다");
        }
        return next;
    }

    /** 운영의 무작위 던지기 대신 이 구현을 쓰게 한다. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        ScriptedThrower scriptedThrower() {
            return new ScriptedThrower();
        }
    }
}
