package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.realtime.RawStompClient.Frame;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 매칭을 실제 서버(웹소켓 포함)로 확인한다: 줄에 서면 짝이 지어져 MATCH_FOUND가 오고, 연결이 끊기면 줄에서 빠진다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ubnori.cors.allowed-origins=http://localhost:5173")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MatchIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final String API = "/api/matches/queue";
    private static final Duration QUIET = Duration.ofMillis(600);

    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired SimpMessagingTemplate template;

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Client> clients = new ArrayList<>();
    private final List<String> gameIds = new ArrayList<>();

    private Member a; // 학교 X
    private Member b; // 학교 Y
    private Member c; // 학교 X

    @BeforeAll
    void createMembers() throws Exception {
        long schoolX = school("통합가대");
        long schoolY = school("통합나대");
        a = member(schoolX);
        b = member(schoolY);
        c = member(schoolX);
    }

    @BeforeEach
    @AfterEach
    void clean() throws Exception {
        for (Client client : clients) {
            client.close();
        }
        clients.clear();
        for (String id : gameIds) {
            redis.delete("game:{" + id + "}:state");
            redis.opsForZSet()
                    .remove(
                            "game:deadlines",
                            "TURN:" + id,
                            "ABSENT:" + id + ":0",
                            "ABSENT:" + id + ":1");
        }
        gameIds.clear();
        for (String pattern : List.of("match:*", "user:*:game")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private long school(String name) {
        jdbc.update(
                "INSERT INTO university (name, short_name, primary_color, active) VALUES (?, ?, '#112233', TRUE)",
                name,
                name);
        return jdbc.queryForObject("SELECT id FROM university WHERE name = ?", Long.class, name);
    }

    private Member member(long schoolId) throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "mi");
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?, mmr = 1000 WHERE id = ?",
                schoolId,
                member.id());
        return member;
    }

    private JsonNode call(MockHttpServletRequestBuilder builder, Member member) throws Exception {
        String body =
                mvc.perform(builder.header("Authorization", "Bearer " + member.accessToken()))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return json.readTree(body).path("data");
    }

    private Client connect(Member member) throws Exception {
        Client client = new Client(member);
        clients.add(client);
        return client;
    }

    private final class Client implements AutoCloseable {

        final Member member;
        final RawStompClient raw;

        Client(Member member) throws Exception {
            this.member = member;
            this.raw = RawStompClient.open(port, ORIGIN);
            raw.sendRaw(RawStompClient.connect(member.accessToken()));
            assertThat(raw.next().command()).isEqualTo("CONNECTED");
            raw.sendRaw(RawStompClient.subscribe("/user/queue/match"));
            awaitSubscribed();
        }

        /** 구독은 확인 응답이 없어서, 서버가 보내 본 확인용 메시지가 도착할 때까지 되풀이한다. */
        private void awaitSubscribed() throws Exception {
            boolean seen = false;
            for (int round = 0; round < 60 && !seen; round++) {
                template.convertAndSendToUser(String.valueOf(member.id()), "/queue/match", "PROBE");
                Frame frame;
                while ((frame = raw.nextWithin(Duration.ofMillis(60))) != null) {
                    seen |= "PROBE".equals(frame.body());
                }
            }
            assertThat(seen).as("구독이 자리 잡았다").isTrue();
        }

        /** 다음 MATCH_FOUND. 없으면 null. */
        JsonNode matchFound(Duration wait) throws Exception {
            Frame frame;
            while ((frame = raw.nextWithin(wait)) != null) {
                try {
                    JsonNode node = json.readTree(frame.body());
                    if ("MATCH_FOUND".equals(node.path("type").asString())) {
                        gameIds.add(node.path("gameId").asString());
                        return node;
                    }
                } catch (RuntimeException ignored) {
                    // 확인용 문자열 등 JSON이 아닌 본문은 건너뛴다.
                }
            }
            return null;
        }

        @Override
        public void close() throws Exception {
            raw.close();
        }
    }

    @Test
    void 다른_학교_둘이_서면_둘_다_같은_판의_MATCH_FOUND를_받는다() throws Exception {
        Client ca = connect(a);
        Client cb = connect(b);

        assertThat(call(post(API), a).path("status").asString()).isEqualTo("WAITING");
        assertThat(call(post(API), b).path("status").asString()).isEqualTo("MATCHED");

        JsonNode forA = ca.matchFound(RawStompClient.WAIT);
        JsonNode forB = cb.matchFound(RawStompClient.WAIT);
        assertThat(forA).isNotNull();
        assertThat(forB).isNotNull();
        assertThat(forA.path("gameId").asString()).isEqualTo(forB.path("gameId").asString());
        assertThat(forA.path("mySeat").asInt()).isNotEqualTo(forB.path("mySeat").asInt());
        assertThat(forA.path("firstSeat").asInt()).isEqualTo(forB.path("firstSeat").asInt());
        assertThat(forA.path("opponent").path("university").path("name").asString())
                .isEqualTo("통합나대");
        assertThat(forB.path("opponent").path("university").path("name").asString())
                .isEqualTo("통합가대");

        JsonNode status = call(get(API), a);
        assertThat(status.path("status").asString()).isEqualTo("MATCHED");
        assertThat(status.path("match").path("gameId").asString())
                .isEqualTo(forA.path("gameId").asString());
    }

    @Test
    void 줄에_선_사람의_연결이_닫히면_줄에서_빠진다() throws Exception {
        Client ca = connect(a);
        assertThat(call(post(API), a).path("status").asString()).isEqualTo("WAITING");

        ca.close();

        String status = "WAITING";
        for (int i = 0; i < 50 && !"NONE".equals(status); i++) {
            Thread.sleep(100);
            status = call(get(API), a).path("status").asString();
        }
        assertThat(status).isEqualTo("NONE");
    }

    @Test
    void 같은_학교_둘은_짝이_안_되고_MATCH_FOUND도_없다() throws Exception {
        Client ca = connect(a);
        Client cc = connect(c);

        call(post(API), a);
        assertThat(call(post(API), c).path("status").asString()).isEqualTo("WAITING");

        assertThat(ca.matchFound(QUIET)).isNull();
        assertThat(cc.matchFound(QUIET)).isNull();
        assertThat(call(delete(API), a).path("status").asString()).isEqualTo("NONE");
        assertThat(call(delete(API), c).path("status").asString()).isEqualTo("NONE");
    }

    @Test
    void 구독이_없는_사람도_조회로_짝이_지어진_판을_찾는다() throws Exception {
        Client cb = connect(b);

        call(post(API), a); // 연결도 구독도 없이 줄에 선다.
        call(post(API), b);

        assertThat(cb.matchFound(RawStompClient.WAIT)).isNotNull();
        JsonNode status = call(get(API), a);
        assertThat(status.path("status").asString()).isEqualTo("MATCHED");
        gameIds.add(status.path("match").path("gameId").asString());
    }
}
