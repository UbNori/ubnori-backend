package com.ubnori.game.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 말판의 길(지름길·완주·빽도)을 칸 번호로 하나하나 확인한다. 칸 번호는 {@link Board}의 그림과 같다. */
class BoardTest {

    private static List<Integer> nodes(int from, int steps) {
        return Board.forward(from, steps).nodes();
    }

    @Test
    void 말판은_29칸이다() {
        assertThat(Board.NODE_COUNT).isEqualTo(29);
        assertThat(IntStream.range(0, 29)).allMatch(Board::isNode);
        assertThat(Board.isNode(-1)).isFalse();
        assertThat(Board.isNode(29)).isFalse();
    }

    @Nested
    class 바깥_테두리 {

        @ParameterizedTest
        @ValueSource(ints = {1, 2, 3, 4, 5})
        void 입학_대기_중인_말은_출발점에서_그_칸_수만큼_간다(int steps) {
            Advance advance = Board.forward(Board.START, steps);

            assertThat(advance.finished()).isFalse();
            assertThat(advance.destination()).isEqualTo(steps);
            assertThat(advance.nodes())
                    .containsExactlyElementsOf(IntStream.rangeClosed(1, steps).boxed().toList());
        }

        @Test
        void 모서리를_그냥_지나치면_지름길을_타지_않는다() {
            // 3에서 3칸: 4, 5(모), 6. 모를 지나쳤을 뿐이라 바깥으로 계속
            assertThat(nodes(3, 3)).containsExactly(4, 5, 6);
            // 8에서 4칸: 9, 10(뒷모), 11, 12
            assertThat(nodes(8, 4)).containsExactly(9, 10, 11, 12);
            // 13에서 3칸: 14, 15, 16
            assertThat(nodes(13, 3)).containsExactly(14, 15, 16);
        }

        @Test
        void 셋째_모서리에서는_지름길이_없다() {
            assertThat(nodes(Board.CORNER_THIRD, 5)).containsExactly(16, 17, 18, 19);
            assertThat(Board.forward(Board.CORNER_THIRD, 5).finished()).isTrue();
        }

        @Test
        void 참먹이에_닿거나_지나치면_완주한다() {
            // 정확히 닿음
            Advance exact = Board.forward(18, 2);
            assertThat(exact.finished()).isTrue();
            assertThat(exact.nodes()).containsExactly(19);
            // 지나침(남는 칸은 버린다)
            Advance over = Board.forward(17, 5);
            assertThat(over.finished()).isTrue();
            assertThat(over.nodes()).containsExactly(18, 19);
            // 마지막 칸에서는 도도 완주
            assertThat(Board.forward(19, 1).finished()).isTrue();
            assertThat(Board.forward(19, 1).nodes()).isEmpty();
        }

        @Test
        void 완주하기_직전_칸에는_멈출_수_있다() {
            Advance stop = Board.forward(18, 1);
            assertThat(stop.finished()).isFalse();
            assertThat(stop.destination()).isEqualTo(19);
        }
    }

    @Nested
    class 지름길 {

        @Test
        void 모에서_멈췄다_출발하면_대각선1로_가서_방을_곧장_지나_셋째_모서리로_나온다() {
            assertThat(nodes(Board.CORNER_MO, 5)).containsExactly(20, 21, 22, 23, 24);
            assertThat(Board.forward(Board.CORNER_MO, 1).destination()).isEqualTo(20);
            // 방(22)을 지나 23에 선다: 방에서 도착점 쪽으로 꺾지 않는다
            assertThat(Board.forward(Board.CORNER_MO, 4).destination()).isEqualTo(23);
        }

        @Test
        void 뒷모에서_멈췄다_출발하면_대각선2로_가서_방을_곧장_지나_도착점_쪽으로_나온다() {
            assertThat(nodes(Board.CORNER_DWIT_MO, 5)).containsExactly(25, 26, 22, 27, 28);
            assertThat(Board.forward(Board.CORNER_DWIT_MO, 3).destination()).isEqualTo(22);
            // 방을 지나 27에 선다
            assertThat(Board.forward(Board.CORNER_DWIT_MO, 4).destination()).isEqualTo(27);
        }

        @Test
        void 방에_멈췄다_출발하면_도착점으로_곧장_나간다() {
            assertThat(Board.forward(Board.CENTER, 1).destination()).isEqualTo(27);
            assertThat(Board.forward(Board.CENTER, 2).destination()).isEqualTo(28);
            Advance three = Board.forward(Board.CENTER, 3);
            assertThat(three.finished()).isTrue();
            assertThat(three.nodes()).containsExactly(27, 28);
        }

        @Test
        void 대각선1_위의_말은_같은_길을_따라_셋째_모서리와_바깥으로_이어진다() {
            assertThat(nodes(20, 5)).containsExactly(21, 22, 23, 24, 15);
            assertThat(nodes(21, 4)).containsExactly(22, 23, 24, 15);
            assertThat(nodes(23, 3)).containsExactly(24, 15, 16);
            assertThat(nodes(24, 2)).containsExactly(15, 16);
            // 방을 지나는 동안에도 도착점 쪽(27)으로 꺾지 않는다
            assertThat(nodes(21, 2)).containsExactly(22, 23);
        }

        @Test
        void 대각선2_위의_말은_도착점_쪽으로_이어진다() {
            assertThat(nodes(25, 4)).containsExactly(26, 22, 27, 28);
            assertThat(nodes(26, 3)).containsExactly(22, 27, 28);
            assertThat(nodes(27, 1)).containsExactly(28);
            assertThat(Board.forward(28, 1).finished()).isTrue();
        }

        @Test
        void 대각선에서도_길을_다_가고_칸이_남으면_완주한다() {
            Advance a = Board.forward(26, 4);
            assertThat(a.finished()).isTrue();
            assertThat(a.nodes()).containsExactly(22, 27, 28);
            Advance b = Board.forward(27, 2);
            assertThat(b.finished()).isTrue();
            assertThat(b.nodes()).containsExactly(28);
        }

        @Test
        void 모에_멈추느냐_지나치느냐에_따라_길이_갈린다() {
            // 3에서 2칸 = 모(5)에 멈춤. 다음 던지기에서 도로 움직이면 지름길
            assertThat(Board.forward(3, 2).destination()).isEqualTo(Board.CORNER_MO);
            assertThat(Board.forward(Board.CORNER_MO, 1).destination()).isEqualTo(20);
            // 3에서 3칸 = 모를 지나 6. 바깥으로 계속
            assertThat(Board.forward(3, 3).destination()).isEqualTo(6);
            assertThat(Board.forward(6, 1).destination()).isEqualTo(7);
        }
    }

    @Nested
    class 완주까지_걸음_수 {

        // 칸 → 도착점까지 정확히 가는 데 필요한 칸 수. 지름길이 얼마나 짧은지 한눈에 보인다.
        private final Map<Integer, Integer> expected =
                Map.ofEntries(
                        Map.entry(0, 20),
                        Map.entry(1, 19),
                        Map.entry(4, 16),
                        Map.entry(5, 11), // 모: 지름길 11칸(바깥으로 가면 15칸)
                        Map.entry(6, 14),
                        Map.entry(9, 11),
                        Map.entry(10, 6), // 뒷모: 지름길 6칸(바깥이면 10칸)
                        Map.entry(11, 9),
                        Map.entry(15, 5),
                        Map.entry(19, 1),
                        Map.entry(20, 10),
                        Map.entry(21, 9),
                        Map.entry(22, 3), // 방: 도착점으로 곧장
                        Map.entry(23, 7),
                        Map.entry(24, 6),
                        Map.entry(25, 5),
                        Map.entry(26, 4),
                        Map.entry(27, 2),
                        Map.entry(28, 1));

        @Test
        void 칸마다_멈추지_않고_도착점까지_가는_칸_수가_맞다() {
            expected.forEach(
                    (node, total) ->
                            assertThat(Board.route(node).size() + 1)
                                    .as("%d번 칸에서 도착점까지", node)
                                    .isEqualTo(total));
        }

        @Test
        void 길은_모든_칸에서_같은_칸을_두_번_지나지_않고_도착점으로_끝난다() {
            for (int from = 0; from < Board.NODE_COUNT; from += 1) {
                List<Integer> route = Board.route(from);
                assertThat(new HashSet<>(route)).as("%d에서의 길", from).hasSameSizeAs(route);
                assertThat(route).doesNotContain(from, Board.START);
            }
        }

        @Test
        void 한_칸씩_가면_방에_매번_멈추므로_지름길로_빠진다() {
            // 21 → 22(방, 멈춤) → 27 → 28 → 도착: 도 4번. 멈추지 않고 방을 지나는 길(23, 24, 15…)과 다르다.
            int at = 21;
            int moves = 0;
            Advance step;
            do {
                step = Board.forward(at, 1);
                moves += 1;
                if (!step.finished()) {
                    at = step.destination();
                }
            } while (!step.finished());

            assertThat(moves).isEqualTo(4);
            assertThat(Board.route(21)).startsWith(22, 23, 24);
        }

        @Test
        void 지름길은_바깥을_도는_것보다_짧다() {
            // 모(5)에서 바깥으로 가면 15칸, 지름길은 11칸. 뒷모(10)에서 바깥은 10칸, 지름길은 6칸
            assertThat(expected.get(5)).isLessThan(20 - 5);
            assertThat(expected.get(10)).isLessThan(20 - 10);
        }
    }

    @Nested
    class 속성_검사 {

        @Test
        void 모든_칸에서_모든_칸_수의_결과가_앞뒤가_맞는다() {
            for (int from = 0; from < Board.NODE_COUNT; from += 1) {
                for (int steps = 1; steps <= Board.MAX_STEPS; steps += 1) {
                    Advance advance = Board.forward(from, steps);
                    List<Integer> passed = advance.nodes();

                    assertThat(passed).as("%d에서 %d칸", from, steps).allMatch(Board::isNode);
                    assertThat(new HashSet<>(passed)).as("같은 칸을 두 번 지나지 않는다").hasSameSizeAs(passed);
                    assertThat(passed).as("출발 칸을 다시 밟지 않는다").doesNotContain(from);
                    assertThat(passed).as("도착점(0)은 밟지 않고 완주로 센다").doesNotContain(Board.START);
                    if (advance.finished()) {
                        assertThat(passed.size()).as("완주는 남은 칸이 있을 때만").isLessThan(steps);
                    } else {
                        assertThat(passed).as("멈추면 정확히 그 칸 수").hasSize(steps);
                    }
                }
            }
        }

        @Test
        void 같은_칸에서_더_많이_가면_앞의_칸들을_그대로_밟은_뒤다() {
            for (int from = 0; from < Board.NODE_COUNT; from += 1) {
                for (int steps = 1; steps < Board.MAX_STEPS; steps += 1) {
                    List<Integer> shorter = Board.forward(from, steps).nodes();
                    List<Integer> longer = Board.forward(from, steps + 1).nodes();
                    assertThat(longer)
                            .as("%d에서 %d칸과 %d칸", from, steps, steps + 1)
                            .startsWith(shorter.toArray(Integer[]::new));
                }
            }
        }

        @Test
        void 임의로_나아갔다가_빽도로_되짚으면_밟은_길을_거꾸로_따라_입학_대기로_돌아온다() {
            Random random = new Random(20261111L);
            for (int walk = 0; walk < 2000; walk += 1) {
                List<Integer> trail = Board.waitingTrail();
                int at = Board.START;
                int moves = 1 + random.nextInt(6);
                for (int m = 0; m < moves; m += 1) {
                    Advance advance = Board.forward(at, 1 + random.nextInt(Board.MAX_STEPS));
                    if (advance.finished()) {
                        break;
                    }
                    trail = Board.extend(trail, advance);
                    at = advance.destination();
                }
                if (trail.size() < 2) {
                    continue;
                }

                // 빽도를 거듭하면 밟은 칸을 정확히 거꾸로 지나 입학 대기에 이른다
                List<Integer> expectedBack = new ArrayList<>(trail.subList(1, trail.size()));
                java.util.Collections.reverse(expectedBack);
                List<Integer> visited = new ArrayList<>();
                List<Integer> current = trail;
                Back back;
                do {
                    visited.add(current.getLast());
                    back = Board.back(current);
                    current = back.trail();
                } while (!back.toWaiting());
                assertThat(visited).as("발자취 %s", trail).containsExactlyElementsOf(expectedBack);
            }
        }

        @Test
        void 한_칸_가고_빽도하면_제자리다() {
            for (int from = 0; from < Board.NODE_COUNT; from += 1) {
                List<Integer> trail = List.of(0, from);
                if (from == 0) {
                    continue;
                }
                Advance one = Board.forward(from, 1);
                if (one.finished()) {
                    continue;
                }
                List<Integer> after = Board.extend(trail, one);
                assertThat(Board.back(after).trail()).as("%d에서 1칸 갔다 빽도", from).isEqualTo(trail);
            }
        }
    }

    @Nested
    class 빽도 {

        @Test
        void 첫_칸에서_빽도를_쓰면_입학_대기로_돌아간다() {
            Back back = Board.back(List.of(0, 1));

            assertThat(back.toWaiting()).isTrue();
            assertThat(back.trail()).isEmpty();
            assertThatIllegalStateException().isThrownBy(back::destination);
        }

        @Test
        void 바깥_테두리에서는_한_칸_물러난다() {
            Back back = Board.back(List.of(0, 1, 2, 3));

            assertThat(back.toWaiting()).isFalse();
            assertThat(back.trail()).containsExactly(0, 1, 2);
            assertThat(back.destination()).isEqualTo(2);
        }

        @Test
        void 셋째_모서리는_온_길에_따라_되돌아갈_칸이_다르다() {
            // 바깥으로 와서 15에 선 말: 14로
            List<Integer> outer = Board.extend(Board.waitingTrail(), Board.forward(0, 5));
            outer = Board.extend(outer, Board.forward(5, 1)); // 5에서 멈췄다 지름길 첫 칸(20)
            assertThat(outer).endsWith(5, 20);

            List<Integer> byOuter = List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15);
            assertThat(Board.back(byOuter).destination()).isEqualTo(14);

            // 대각선1로 와서 15에 선 말: 24로
            List<Integer> byDiagonal = List.of(0, 1, 2, 3, 4, 5, 20, 21, 22, 23, 24, 15);
            assertThat(Board.back(byDiagonal).destination()).isEqualTo(24);
        }

        @Test
        void 방은_온_대각선에_따라_되돌아갈_칸이_다르다() {
            List<Integer> byD1 = List.of(0, 1, 2, 3, 4, 5, 20, 21, 22);
            assertThat(Board.back(byD1).destination()).isEqualTo(21);

            List<Integer> byD2 = List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 25, 26, 22);
            assertThat(Board.back(byD2).destination()).isEqualTo(26);
        }

        @Test
        void 방에서_출발해_나간_말은_방으로_되돌아간다() {
            List<Integer> trail = List.of(0, 1, 2, 3, 4, 5, 20, 21, 22, 27);

            Back first = Board.back(trail);
            assertThat(first.destination()).isEqualTo(22);
            assertThat(Board.back(first.trail()).destination()).isEqualTo(21);
        }

        @Test
        void 빽도_뒤에_앞으로_가면_그_칸의_길을_따른다() {
            // 24에서 빽도해 23이 되면, 거기서 다시 1칸 가면 24
            Back back = Board.back(List.of(0, 1, 2, 3, 4, 5, 20, 21, 22, 23, 24));
            assertThat(back.destination()).isEqualTo(23);
            assertThat(Board.forward(back.destination(), 1).destination()).isEqualTo(24);
        }

        @ParameterizedTest
        @CsvSource({"''", "0", "'1,2'", "'5,6'"})
        void 발자취가_올바르지_않으면_거절한다(String trailText) {
            List<Integer> trail =
                    trailText.isBlank()
                            ? List.of()
                            : java.util.Arrays.stream(trailText.split(","))
                                    .map(Integer::parseInt)
                                    .toList();

            assertThatIllegalArgumentException().isThrownBy(() -> Board.back(trail));
        }
    }

    @Nested
    class 잘못된_입력 {

        @ParameterizedTest
        @ValueSource(ints = {0, -1, 6, 100})
        void 이동_칸_수는_1에서_5까지만_허용한다(int steps) {
            assertThatIllegalArgumentException().isThrownBy(() -> Board.forward(3, steps));
        }

        @ParameterizedTest
        @ValueSource(ints = {-1, 29, 100})
        void 없는_칸은_거절한다(int node) {
            assertThatIllegalArgumentException().isThrownBy(() -> Board.forward(node, 1));
        }

        @Test
        void 완주한_말은_도착_칸이_없다() {
            assertThatIllegalStateException().isThrownBy(() -> Board.forward(19, 1).destination());
        }

        @Test
        void 결과의_칸_목록은_바꿀_수_없다() {
            Advance advance = Board.forward(0, 3);

            assertThatExceptionOfType(UnsupportedOperationException.class)
                    .isThrownBy(() -> advance.nodes().add(99));
        }
    }
}
