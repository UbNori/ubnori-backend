package com.ubnori.ranking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class SchoolScorePropertiesTest {

    private static SchoolScoreProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("ubnori.ranking.school", SchoolScoreProperties.class);
    }

    @Test
    void 기본값은_상한_주_20_시즌_100_자격_주_20_시즌_50이다() {
        SchoolScoreProperties properties = bind(Map.of());

        assertThat(properties.cap(PeriodKind.WEEK)).isEqualTo(20);
        assertThat(properties.cap(PeriodKind.SEASON)).isEqualTo(100);
        assertThat(properties.minGames(PeriodKind.WEEK)).isEqualTo(20);
        assertThat(properties.minGames(PeriodKind.SEASON)).isEqualTo(50);
    }

    @Test
    void 설정_이름으로_값을_바꾼다() {
        SchoolScoreProperties properties =
                bind(
                        Map.of(
                                "ubnori.ranking.school.week-cap", "2",
                                "ubnori.ranking.school.season-cap", "3",
                                "ubnori.ranking.school.week-min-games", "4",
                                "ubnori.ranking.school.season-min-games", "5"));

        assertThat(properties.cap(PeriodKind.WEEK)).isEqualTo(2);
        assertThat(properties.cap(PeriodKind.SEASON)).isEqualTo(3);
        assertThat(properties.minGames(PeriodKind.WEEK)).isEqualTo(4);
        assertThat(properties.minGames(PeriodKind.SEASON)).isEqualTo(5);
    }

    @Test
    void 네_값은_모두_1_이상이어야_한다() {
        for (String key :
                new String[] {"week-cap", "season-cap", "week-min-games", "season-min-games"}) {
            assertThatThrownBy(() -> bind(Map.of("ubnori.ranking.school." + key, "0")))
                    .isInstanceOf(BindException.class)
                    .hasRootCauseMessage("ubnori.ranking.school." + key + "은 1 이상이어야 한다: 0");
        }
    }
}
