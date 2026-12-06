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

/** 친선전 방을 실제 서버(웹소켓 포함)로 확인한다: 입장하면 두 사람 모두 MATCH_FOUND를 받고, 방장의 연결이 끊겨도 방은 남는다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ubnori.cors.allowed-origins=http://localhost:5173")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RoomIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final String ROOMS = "/api/rooms";
    private static final String QUEUE = "/api/matches/queue";

    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired SimpMessagingTemplate template;

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Client> clients = new ArrayList<>();
    private final List<String> gameIds = new ArrayList<>();

    private Member host;
    private Member guest;

    @BeforeAll
    void createMembers() throws Exception {
        jdbc.update(
                "INSERT INTO university (name, short_name, primary_color, active) VALUES ('방통합대', '방통합대', '#112233', TRUE)");
        long school =
                jdbc.queryForObject("SELECT id FROM university WHERE name = '방통합대'", Long.class);
        host = member(school);
        guest = member(school);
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
        for (String pattern : List.of("match:*", "user:*:game", "room:*", "user:*:room")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private Member member(long schoolId) throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "ri");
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
        return json.readTree(body);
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

    private String createRoom(Member who) throws Exception {
        JsonNode created = call(post(ROOMS), who);
        assertThat(created.path("data").path("status").asString()).isEqualTo("OPEN");
        return created.path("data").path("code").asString();
    }

    @Test
    void 입장하면_둘_다_같은_판의_MATCH_FOUND를_받는다() throws Exception {
        Client ch = connect(host);
        Client cg = connect(guest);
        String code = createRoom(host);

        JsonNode joined = call(post(ROOMS + "/{code}/join", code), guest).path("data");
        assertThat(joined.path("status").asString()).isEqualTo("MATCHED");

        JsonNode forHost = ch.matchFound(RawStompClient.WAIT);
        JsonNode forGuest = cg.matchFound(RawStompClient.WAIT);
        assertThat(forHost).isNotNull();
        assertThat(forGuest).isNotNull();
        assertThat(forHost.path("mode").asString()).isEqualTo("FRIENDLY");
        assertThat(forGuest.path("mode").asString()).isEqualTo("FRIENDLY");
        assertThat(forHost.path("gameId").asString()).isEqualTo(forGuest.path("gameId").asString());
        assertThat(forHost.path("mySeat").asInt()).isNotEqualTo(forGuest.path("mySeat").asInt());
        assertThat(forHost.path("firstSeat").asInt()).isEqualTo(forGuest.path("firstSeat").asInt());
        assertThat(joined.path("match").path("gameId").asString())
                .isEqualTo(forGuest.path("gameId").asString());

        JsonNode hostStatus = call(get(ROOMS + "/mine"), host).path("data");
        assertThat(hostStatus.path("status").asString()).isEqualTo("MATCHED");
        assertThat(hostStatus.path("match").path("gameId").asString())
                .isEqualTo(forHost.path("gameId").asString());
    }

    @Test
    void 방장이_취소한_뒤_입장하면_404다() throws Exception {
        Client ch = connect(host);
        Client cg = connect(guest);
        String code = createRoom(host);

        assertThat(call(delete(ROOMS + "/mine"), host).path("data").path("status").asString())
                .isEqualTo("NONE");

        JsonNode late = call(post(ROOMS + "/{code}/join", code), guest);
        assertThat(late.path("error").path("code").asString()).isEqualTo("ROOM_NOT_FOUND");
        assertThat(ch.matchFound(Duration.ofMillis(600))).isNull();
        assertThat(cg.matchFound(Duration.ofMillis(600))).isNull();
    }

    @Test
    void 방장의_연결이_끊겨도_방은_남는다() throws Exception {
        Client ch = connect(host);
        String code = createRoom(host);

        ch.close();
        // 연결이 끊긴 일이 서버에 전해질 시간을 준다(줄은 이때 비워지므로, 방도 비워지는지 확인하려는 것).
        Thread.sleep(1500);

        JsonNode mine = call(get(ROOMS + "/mine"), host).path("data");
        assertThat(mine.path("status").asString()).isEqualTo("OPEN");
        assertThat(mine.path("code").asString()).isEqualTo(code);

        JsonNode joined = call(post(ROOMS + "/{code}/join", code), guest).path("data");
        assertThat(joined.path("status").asString()).isEqualTo("MATCHED");
        gameIds.add(joined.path("match").path("gameId").asString());
    }

    @Test
    void 줄에_선_회원은_방을_만들_수_없고_방장은_줄에_설_수_없다() throws Exception {
        assertThat(call(post(QUEUE), guest).path("data").path("status").asString())
                .isEqualTo("WAITING");
        assertThat(call(post(ROOMS), guest).path("error").path("code").asString())
                .isEqualTo("ROOM_IN_QUEUE");
        call(delete(QUEUE), guest);

        createRoom(host);
        assertThat(call(post(QUEUE), host).path("error").path("code").asString())
                .isEqualTo("MATCH_HAS_ROOM");
    }
}
