/**
 * 윷 규칙 엔진. 말판 그래프, 던지기, 이동, 잡기·업기·날기, 승리 판정을 담는다.
 *
 * <p><b>Spring·JPA·Jackson 등 프레임워크에 의존하지 않는 순수 Java</b>다. 규칙을 빠르게 단위 테스트하고, 서버의 어느 계층에서든 같은 판정을 쓰기
 * 위해서다(이 약속은 {@code EnginePurityTest}가 지킨다).
 */
package com.ubnori.game.engine;
