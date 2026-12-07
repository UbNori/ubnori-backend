package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.game.state.GameMode;
import com.ubnori.match.MatchFoundEvent;
import com.ubnori.match.MatchView;
import com.ubnori.university.dto.MascotResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 클라이언트와의 약속인 MATCH_FOUND 모양을 JSON 글자 그대로 고정한다. */
class MatchMessagesTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private static MatchFoundEvent event(MascotResponse mascot) {
        return event(mascot, GameMode.QUICK);
    }

    private static MatchFoundEvent event(MascotResponse mascot, GameMode mode) {
        return new MatchFoundEvent(
                7,
                new MatchView(
                        "g1",
                        0,
                        new MatchView.Opponent(
                                "상대닉",
                                new MatchView.School(
                                        3L,
                                        "서울대학교",
                                        "서울대",
                                        "#112233",
                                        "/api/universities/3/symbol?v=abc"),
                                mascot)),
                1,
                mode);
    }

    @Test
    void 마스코트가_있으면_약속한_모양이다() {
        String actual =
                json.writeValueAsString(
                        MatchMessages.MatchFoundMessage.of(
                                event(
                                        new MascotResponse(
                                                "수리", "https://i/m.png", "https://i/p.png"))));

        assertThat(actual)
                .isEqualTo(
                        "{\"type\":\"MATCH_FOUND\",\"gameId\":\"g1\",\"mySeat\":0,\"firstSeat\":1,"
                                + "\"mode\":\"QUICK\",\"opponent\":{\"nickname\":\"상대닉\",\"university\":{\"id\":3,"
                                + "\"name\":\"서울대학교\",\"shortName\":\"서울대\",\"primaryColor\":\"#112233\","
                                + "\"symbolUrl\":\"/api/universities/3/symbol?v=abc\"},"
                                + "\"mascot\":{\"name\":\"수리\",\"imageUrl\":\"https://i/m.png\","
                                + "\"pieceSpriteUrl\":\"https://i/p.png\"}}}");
    }

    @Test
    void 마스코트가_없으면_null로_나간다() {
        String actual = json.writeValueAsString(MatchMessages.MatchFoundMessage.of(event(null)));

        assertThat(actual).endsWith("\"mascot\":null}}");
    }

    @Test
    void 친선전은_mode가_FRIENDLY로_나간다() {
        String actual =
                json.writeValueAsString(
                        MatchMessages.MatchFoundMessage.of(event(null, GameMode.FRIENDLY)));

        assertThat(actual).contains("\"firstSeat\":1,\"mode\":\"FRIENDLY\",\"opponent\"");
    }
}
