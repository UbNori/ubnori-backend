package com.ubnori.ranking;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EloTest {

    @ParameterizedTest
    @CsvSource({
        "1000,1000,16",
        "1200,1000,8",
        "1000,1200,24",
        "1000,1500,30",
        "1500,1000,2",
        "2000,1000,0",
        "1000,2000,32"
    })
    void 점수_차에_따른_증감(int winner, int loser, int expected) {
        assertThat(Elo.delta(winner, loser)).isEqualTo(expected);
    }
}
