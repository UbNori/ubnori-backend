package com.ubnori.game.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * 윷판(29칸)과 말의 길. 규칙은 모두 이 클래스의 정적 함수로, 상태를 갖지 않는다.
 *
 * <h2>칸 번호</h2>
 *
 * <pre>
 *   10 ── 9 ─ 8 ─ 7 ─ 6 ── 5          바깥 테두리: 0~19 (반시계 방향, 0에서 출발해 0으로 돌아온다)
 *   │ 25                 20 │          안쪽 대각선 1(D1): 5 → 20 → 21 → 22 → 23 → 24 → 15
 *  11    26            21   4          안쪽 대각선 2(D2): 10 → 25 → 26 → 22 → 27 → 28 → 0
 *   │         22(방)         │         22는 두 대각선이 만나는 방(중앙)
 *  12    23            27   3
 *   │ 24                 28 │
 *   15 ─16 ─17 ─18 ─19 ── 0(참먹이)
 * </pre>
 *
 * <p>0은 출발점이자 도착점(참먹이)이다. 말은 0에 머물지 않는다: 입학 대기 중인 말은 "0에서 출발"하고, 0에 닿거나 지나가면 날기(완주)다. 5는 모, 10은 뒷모,
 * 15는 세 번째 모서리, 22는 방이다.
 *
 * <h2>지름길</h2>
 *
 * <p>모(5)·뒷모(10)·방(22)에서 <b>한 번 멈췄다가 다시 움직일 때만</b> 대각선을 탄다. 그냥 지나가면 가지 않는다.
 *
 * <ul>
 *   <li>5에서 출발하면 D1을 탄다(방 22를 지나 곧장 23, 24를 거쳐 15로 나온다).
 *   <li>10에서 출발하면 D2를 탄다(방 22를 지나 27, 28로 곧장 도착점으로 나온다).
 *   <li>22에서 출발하면 도착점으로 곧장 나간다(27, 28, 도착점).
 *   <li>대각선 위에서는 같은 대각선을 따라 계속 간다. 방 22를 지나칠 때는 방향을 바꾸지 않는다.
 *   <li>15는 모서리지만 지름길이 없다(바깥 테두리로 계속).
 * </ul>
 *
 * <h2>빽도</h2>
 *
 * <p>빽도는 "온 길을 한 칸 되짚는다". 15와 22는 바깥에서 왔는지 대각선에서 왔는지에 따라 되돌아갈 칸이 달라, 말이 밟은 칸을 모두 적어 둔
 * <b>발자취(trail)</b>로 처리한다. 발자취는 출발점 0으로 시작해 지나간 모든 칸을 순서대로 담는다.
 */
public final class Board {

    /** 칸 수. */
    public static final int NODE_COUNT = 29;

    /** 출발점이자 도착점(참먹이). 말이 머무는 칸이 아니다. */
    public static final int START = 0;

    /** 모(첫 모서리). 여기서 멈췄다 움직이면 D1을 탄다. */
    public static final int CORNER_MO = 5;

    /** 뒷모(둘째 모서리). 여기서 멈췄다 움직이면 D2를 탄다. */
    public static final int CORNER_DWIT_MO = 10;

    /** 셋째 모서리. 지름길이 없다. */
    public static final int CORNER_THIRD = 15;

    /** 방(중앙). 여기서 멈췄다 움직이면 도착점으로 곧장 나간다. */
    public static final int CENTER = 22;

    /** 던지기 결과로 나올 수 있는 가장 큰 이동 칸 수(모). */
    public static final int MAX_STEPS = 5;

    private static final int OUTER_LAST = 19;

    /** 칸마다 앞으로 나아갈 때의 길(다음 칸들). 끝에 이르면 완주. 인덱스 = 출발 칸 번호. */
    private static final List<List<Integer>> ROUTES = buildRoutes();

    private Board() {}

    /** 이 칸이 판 위의 칸인지(0~28). */
    public static boolean isNode(int node) {
        return node >= 0 && node < NODE_COUNT;
    }

    /**
     * 말이 {@code from}에서 {@code steps}칸 앞으로 갔을 때의 결과. 입학 대기 중인 말은 {@link #START}에서 출발한다.
     *
     * @param steps 1~5(도·개·걸·윷·모)
     */
    public static Advance forward(int from, int steps) {
        requireNode(from);
        if (steps < 1 || steps > MAX_STEPS) {
            throw new IllegalArgumentException("이동 칸 수는 1~" + MAX_STEPS + "이어야 한다: " + steps);
        }
        List<Integer> route = ROUTES.get(from);
        if (steps > route.size()) {
            // 길을 다 가고도 칸이 남았다 = 참먹이에 닿거나 지나쳤다(날기)
            return new Advance(route, true);
        }
        return new Advance(route.subList(0, steps), false);
    }

    /**
     * {@code from}에서 <b>멈추지 않고 끝까지</b> 갈 때 밟는 칸들(도착점은 담기지 않는다). 던지기 결과 하나로는 최대 5칸까지만 가므로, 화면이 "이
     * 칸에서 앞으로 어디로 이어지는지" 보여 주거나 규칙을 점검할 때 쓴다. 실제 이동은 {@link #forward}로 한다.
     */
    public static List<Integer> route(int from) {
        requireNode(from);
        return ROUTES.get(from);
    }

    /**
     * 빽도: 온 길을 한 칸 되짚는다.
     *
     * @param trail 말의 발자취(출발점 0으로 시작해 지나간 모든 칸). 판 위의 말은 길이가 2 이상이다
     * @return 한 칸 물러난 발자취. 첫 칸에 있었다면 입학 대기로 돌아간다
     */
    public static Back back(List<Integer> trail) {
        if (trail.size() < 2 || trail.getFirst() != START) {
            throw new IllegalArgumentException(
                    "판 위 말의 발자취는 출발점(0)으로 시작하고 길이가 2 이상이어야 한다: " + trail);
        }
        List<Integer> shorter = trail.subList(0, trail.size() - 1);
        if (shorter.size() == 1) {
            return new Back(List.of(), true);
        }
        return new Back(shorter, false);
    }

    /** 발자취에 이동한 칸들을 이어 붙인다. */
    public static List<Integer> extend(List<Integer> trail, Advance advance) {
        List<Integer> extended = new ArrayList<>(trail);
        extended.addAll(advance.nodes());
        return extended;
    }

    /** 입학 대기 중인 말의 발자취(출발점만). */
    public static List<Integer> waitingTrail() {
        return List.of(START);
    }

    private static void requireNode(int node) {
        if (!isNode(node)) {
            throw new IllegalArgumentException("없는 칸이다: " + node);
        }
    }

    /**
     * 칸마다 "여기서 출발해 앞으로 갈 때 밟는 칸들"을 만든다. 마지막 칸 다음은 도착점(완주)이다.
     *
     * <p>말은 멈춘 칸에서 다시 움직이기 시작할 때만 지름길을 고르므로, 길은 출발 칸만으로 정해진다.
     */
    private static List<List<Integer>> buildRoutes() {
        List<Integer> d1ToThird = concat(List.of(20, 21, 22, 23, 24), outerFrom(CORNER_THIRD));
        List<List<Integer>> routes = new ArrayList<>();
        for (int node = 0; node < NODE_COUNT; node += 1) {
            routes.add(
                    List.copyOf(
                            switch (node) {
                                // 모서리·방에서 멈췄다 출발: 지름길
                                case CORNER_MO -> d1ToThird;
                                case CORNER_DWIT_MO -> List.of(25, 26, 22, 27, 28);
                                case CENTER -> List.of(27, 28);
                                // 대각선 위: 같은 대각선을 따라 계속(방을 지나쳐도 방향을 바꾸지 않는다)
                                case 20 -> d1ToThird.subList(1, d1ToThird.size());
                                case 21 -> d1ToThird.subList(2, d1ToThird.size());
                                case 23 -> d1ToThird.subList(4, d1ToThird.size());
                                case 24 -> d1ToThird.subList(5, d1ToThird.size());
                                case 25 -> List.of(26, 22, 27, 28);
                                case 26 -> List.of(22, 27, 28);
                                case 27 -> List.of(28);
                                case 28 -> List.of();
                                // 바깥 테두리(0~19): 모서리를 그냥 지나치면 지름길 없이 계속
                                default -> outerFrom(node + 1);
                            }));
        }
        return List.copyOf(routes);
    }

    /** 바깥 테두리를 {@code first}부터 19까지. */
    private static List<Integer> outerFrom(int first) {
        List<Integer> nodes = new ArrayList<>();
        for (int n = first; n <= OUTER_LAST; n += 1) {
            nodes.add(n);
        }
        return nodes;
    }

    private static List<Integer> concat(List<Integer> a, List<Integer> b) {
        List<Integer> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }
}
