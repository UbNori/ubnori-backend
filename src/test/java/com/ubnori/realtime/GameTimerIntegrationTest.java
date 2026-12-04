package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.DeadlineIndexAccess;
import com.ubnori.game.state.GameSeeder;
import com.ubnori.game.state.GameSeederConfig;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.game.state.GameTimerScanner;
import com.ubnori.game.state.TestClock;
import com.ubnori.game.state.TestClockConfig;
import com.ubnori.realtime.RawStompClient.Frame;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 턴 타이머·이탈·재접속을 실제 서버로 확인한다. 시간은 {@link TestClock}을 움직이고 검사기는 {@code scanOnce()}를 직접 불러서, 기다림 없이
 * 마감과 유예를 지나게 한다. 던지기 결과는 {@link ScriptedThrower}로 정한다.
 */
@Import({
    TestcontainersConfiguration.class,
    ScriptedThrower.Config.class,
    GameSeederConfig.class,
    TestClockConfig.class,
    DeadlineIndexAccess.class
})
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "ubnori.cors.allowed-origins=http://localhost:5173",
            // 테스트 시계를 크게 움직여도 연결 기록이 만료되지 않게 한다.
            "ubnori.game.presence.ttl=10m"
        })
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GameTimerIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final Duration QUIET = Duration.ofMillis(600);
    private static final Duration PAST_DEADLINE = Duration.ofSeconds(21);
    private static final Duration PAST_GRACE = Duration.ofSeconds(61);

    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired GameSessionService games;
    @Autowired GameSeeder seeder;
    @Autowired ScriptedThrower thrower;
    @Autowired SimpMessagingTemplate template;
    @Autowired TestClock clock;
    @Autowired GameTimerScanner scanner;
    @Autowired DeadlineIndexAccess index;

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Client> clients = new ArrayList<>();

    private Member a;
    private Member b;
    private Member c;

    @BeforeAll
    void createMembers() throws Exception {
        a = member();
        b = member();
        c = member();
    }

    @BeforeEach
    void clearIndex() {
        // 다른 테스트가 남긴 항목(이미 지난 시각)이 이 테스트의 검사에 섞이지 않게 한다. 테스트는 한 번에 하나씩 돈다.
        index.clear();
    }

    @AfterEach
    void closeClients() throws Exception {
        for (Client client : clients) {
            client.close();
        }
        clients.clear();
        thrower.clear();
    }

    private Member member() throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "gti");
        jdbc.update(
                "UPDATE users SET role = ?, account_status = ? WHERE id = ?",
                Role.USER.name(),
                AccountStatus.ACTIVE.name(),
                member.id());
        return member;
    }

    private GameSession newGame() {
        return games.create(List.of(a.id(), b.id()), 0);
    }

    private Client connect(GameSession game, Member member, boolean joinTopic) throws Exception {
        Client client = new Client(game.gameId(), member, joinTopic);
        clients.add(client);
        return client;
    }

    /** 서버가 요청을 처리해 이 상태 번호가 될 때까지 기다린다. */
    private void awaitSeq(String gameId, long seq) throws InterruptedException {
        for (int i = 0; i < 100 && games.get(gameId, a.id()).seq() < seq; i += 1) {
            Thread.sleep(50);
        }
        assertThat(games.get(gameId, a.id()).seq()).isEqualTo(seq);
    }

    private void passDeadlineAndScan() {
        clock.advance(PAST_DEADLINE);
        scanner.scanOnce();
    }

    private final class Client implements AutoCloseable {

        final String gameId;
        final String topic;
        final Member member;
        final RawStompClient raw;

        Client(String gameId, Member member, boolean joinTopic) throws Exception {
            this.gameId = gameId;
            this.topic = "/topic/games/" + gameId;
            this.member = member;
            this.raw = RawStompClient.open(port, ORIGIN);
            raw.sendRaw(RawStompClient.connect(member.accessToken()));
            assertThat(raw.next().command()).isEqualTo("CONNECTED");
            raw.sendRaw(RawStompClient.subscribe("/user/queue/errors"));
            raw.sendRaw(RawStompClient.subscribe("/user/queue/snapshot"));
            if (joinTopic) {
                raw.sendRaw(RawStompClient.subscribe(topic));
            }
            awaitSubscribed(joinTopic);
        }

        /** 구독은 확인 응답이 없어서, 서버가 보내 본 확인용 메시지가 모든 길에 도착할 때까지 되풀이한다. */
        private void awaitSubscribed(boolean joinTopic) throws Exception {
            boolean[] seen = {!joinTopic, false, false};
            for (int round = 0; round < 60 && !(seen[0] && seen[1] && seen[2]); round++) {
                if (joinTopic) {
                    template.convertAndSend(topic, "PROBE");
                }
                template.convertAndSendToUser(
                        String.valueOf(member.id()), "/queue/errors", "PROBE");
                template.convertAndSendToUser(
                        String.valueOf(member.id()), "/queue/snapshot", "PROBE");
                Frame frame;
                while ((frame = raw.nextWithin(Duration.ofMillis(60))) != null) {
                    String destination = frame.header("destination");
                    if (topic.equals(destination) && "PROBE".equals(frame.body())) {
                        seen[0] = true;
                    } else if ("/user/queue/errors".equals(destination)
                            && "PROBE".equals(frame.body())) {
                        seen[1] = true;
                    } else if ("/user/queue/snapshot".equals(destination)
                            && "PROBE".equals(frame.body())) {
                        seen[2] = true;
                    }
                }
            }
            assertThat(seen).as("구독이 자리 잡았다").containsOnly(true);
        }

        void send(String action, String body) throws Exception {
            raw.sendRaw(RawStompClient.send("/app/games/" + gameId + "/" + action, body));
        }

        /** 지정한 종류의 다음 메시지. 다른 종류(접속 알림, 확인용 문자열)는 건너뛴다. */
        JsonNode next(String type) throws Exception {
            while (true) {
                Frame frame = raw.next();
                assertThat(frame).as("%s 메시지를 기다렸다", type).isNotNull();
                JsonNode node = parse(frame);
                if (node != null && type.equals(node.path("type").asString())) {
                    return node;
                }
            }
        }

        /** 이 시간 동안 이 종류의 메시지는 오지 않는다. */
        void assertNone(String type) throws Exception {
            Frame frame;
            while ((frame = raw.nextWithin(QUIET)) != null) {
                JsonNode node = parse(frame);
                if (node != null) {
                    assertThat(node.path("type").asString())
                            .as("받지 않아야 할 메시지: %s", frame.body())
                            .isNotEqualTo(type);
                }
            }
        }

        @Override
        public void close() throws Exception {
            raw.close();
        }
    }

    /** JSON 객체가 아닌 프레임(확인용 문자열)은 null. */
    private JsonNode parse(Frame frame) {
        try {
            JsonNode node = json.readTree(frame.body());
            return node.isObject() ? node : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<String> eventTypes(JsonNode action) {
        List<String> types = new ArrayList<>();
        action.get("events").forEach(event -> types.add(event.get("type").asString()));
        return types;
    }

    // ---- 자동 진행 ----

    @Test
    void 마감이_지나면_서버가_대신_던지고_이어서_말을_움직여_두_사람에게_알린다() throws Exception {
        GameSession game = newGame();
        Client first = connect(game, a, true);
        Client second = connect(game, b, true);
        thrower.script(YutResult.GAE);

        passDeadlineAndScan();

        for (Client client : List.of(first, second)) {
            JsonNode thrown = client.next("ACTION");
            assertThat(thrown.get("seq").longValue()).isEqualTo(1);
            assertThat(thrown.get("auto").booleanValue()).isTrue();
            assertThat(thrown.get("deadline").longValue()).isEqualTo(clock.millis() + 20_000);
            assertThat(thrown.get("serverTime").longValue()).isEqualTo(clock.millis());
            assertThat(eventTypes(thrown)).containsExactly("THROWN");
        }

        passDeadlineAndScan();

        for (Client client : List.of(first, second)) {
            JsonNode moved = client.next("ACTION");
            assertThat(moved.get("seq").longValue()).isEqualTo(2);
            assertThat(moved.get("auto").booleanValue()).isTrue();
            assertThat(eventTypes(moved)).containsExactly("MOVED", "TURN_CHANGED");
        }
        assertThat(games.get(game.gameId(), a.id()).game().side(0).piece(0).node()).isEqualTo(2);
    }

    @Test
    void 연속_세_번째_시간_초과는_기권패로_두_사람에게_이유와_함께_알린다() throws Exception {
        String id = UUID.randomUUID().toString();
        seeder.seed(
                new GameSession(
                        id,
                        List.of(a.id(), b.id()),
                        0,
                        Game.start(0),
                        clock.instant().truncatedTo(ChronoUnit.MILLIS).plusSeconds(20),
                        List.of(2, 0),
                        null));
        GameSession game = games.get(id, a.id());
        Client first = connect(game, a, true);
        Client second = connect(game, b, true);

        passDeadlineAndScan();

        for (Client client : List.of(first, second)) {
            JsonNode over = client.next("ACTION");
            assertThat(over.get("auto").booleanValue()).isTrue();
            assertThat(over.get("deadline").isNull()).isTrue();
            assertThat(eventTypes(over)).containsExactly("GAME_OVER");
            JsonNode event = over.get("events").get(0);
            assertThat(event.get("winnerSeat").intValue()).isEqualTo(1);
            assertThat(event.get("reason").asString()).isEqualTo("IDLE_FORFEIT");
        }
    }

    @Test
    void 끝난_판은_마감이_지나도_아무것도_알리지_않는다() throws Exception {
        String id = UUID.randomUUID().toString();
        seeder.seed(
                new GameSession(
                        id,
                        List.of(a.id(), b.id()),
                        0,
                        Game.start(0),
                        clock.instant().truncatedTo(ChronoUnit.MILLIS).plusSeconds(20),
                        List.of(2, 0),
                        null));
        Client first = connect(games.get(id, a.id()), a, true);
        passDeadlineAndScan();
        first.next("ACTION");

        clock.advance(Duration.ofMinutes(5));
        scanner.scanOnce();

        first.assertNone("ACTION");
    }

    // ---- 이탈과 재접속 ----

    @Test
    void 연결이_모두_끊기면_상대에게_알리고_유예가_지나면_기권패다() throws Exception {
        GameSession game = newGame();
        Client stays = connect(game, a, true);
        Client leaves = connect(game, b, true);
        stays.next("PRESENCE"); // 자기 입장
        thrower.script(YutResult.GAE);

        long before = clock.millis();
        leaves.close();

        JsonNode left = stays.next("PRESENCE");
        while (left.get("connected").booleanValue()) {
            left = stays.next("PRESENCE");
        }
        assertThat(left.get("seat").intValue()).isEqualTo(1);
        assertThat(left.get("graceDeadline").longValue()).isEqualTo(before + 60_000);

        clock.advance(PAST_GRACE);
        scanner.scanOnce();

        JsonNode action = stays.next("ACTION");
        while (!eventTypes(action).contains("GAME_OVER")) {
            action = stays.next("ACTION");
        }
        JsonNode over = action.get("events").get(action.get("events").size() - 1);
        assertThat(over.get("winnerSeat").intValue()).isZero();
        assertThat(over.get("reason").asString()).isEqualTo("ABSENT_FORFEIT");
        assertThat(action.get("auto").booleanValue()).isTrue();
    }

    @Test
    void 같은_사람의_탭_둘_중_하나만_닫으면_이탈이_아니다() throws Exception {
        GameSession game = newGame();
        Client tab1 = connect(game, a, true);
        Client tab2 = connect(game, a, true);
        Client other = connect(game, b, true);
        thrower.script(YutResult.GAE);

        tab1.close();

        other.assertNone("PRESENCE");
        assertThat(index.dueOf("ABSENT:" + game.gameId() + ":0")).isEmpty();
        clock.advance(PAST_GRACE);
        scanner.scanOnce();
        assertThat(games.get(game.gameId(), a.id()).endReason()).isNull();
        assertThat(tab2.raw.isOpen()).isTrue();
    }

    @Test
    void 끊겼다_유예_안에_다시_구독하면_기권패가_아니다() throws Exception {
        GameSession game = newGame();
        Client stays = connect(game, a, true);
        Client leaves = connect(game, b, true);
        thrower.script(YutResult.GAE);
        leaves.close();
        JsonNode left = stays.next("PRESENCE");
        while (left.get("connected").booleanValue()) {
            left = stays.next("PRESENCE");
        }
        clock.advance(Duration.ofSeconds(30));

        connect(game, b, true);

        JsonNode back = stays.next("PRESENCE");
        assertThat(back.get("seat").intValue()).isEqualTo(1);
        assertThat(back.get("connected").booleanValue()).isTrue();
        assertThat(back.get("graceDeadline").isNull()).isTrue();
        assertThat(index.dueOf("ABSENT:" + game.gameId() + ":1")).isEmpty();
        clock.advance(PAST_GRACE);
        scanner.scanOnce();
        assertThat(games.get(game.gameId(), a.id()).endReason()).isNull();
    }

    @Test
    void 아무도_입장하지_않은_새_게임은_유예_뒤_작은_자리가_진다() throws Exception {
        GameSession game = newGame();
        thrower.script(YutResult.GAE);

        clock.advance(PAST_GRACE);
        scanner.scanOnce();

        GameSession after = games.get(game.gameId(), a.id());
        assertThat(after.game().winnerSeat()).isEqualTo(1);
        assertThat(after.endReason()).isEqualTo(GameEvent.GameOver.Reason.ABSENT_FORFEIT);
    }

    // ---- 재접속: 상태 내려주기 ----

    @Test
    void sync는_요청한_참가자에게만_지금_상태_전체를_보낸다() throws Exception {
        GameSession game = newGame();
        Client first = connect(game, a, true);
        Client second = connect(game, b, true);
        Client outsider = connect(game, c, false);
        thrower.script(YutResult.DO);
        first.send("throw", "{\"seq\":0}");
        first.next("ACTION");
        second.next("ACTION");
        first.send("move", "{\"seq\":1,\"result\":\"DO\",\"pieceId\":0}");
        first.next("ACTION");
        second.next("ACTION");

        second.send("sync", "{}");

        JsonNode snapshot = second.next("SNAPSHOT");
        assertThat(snapshot.get("gameId").asString()).isEqualTo(game.gameId());
        assertThat(snapshot.get("seq").longValue()).isEqualTo(2);
        assertThat(snapshot.get("mySeat").intValue()).isEqualTo(1);
        assertThat(snapshot.get("currentSeat").intValue()).isEqualTo(1);
        assertThat(snapshot.get("winnerSeat").isNull()).isTrue();
        assertThat(snapshot.get("endReason").isNull()).isTrue();
        assertThat(snapshot.get("serverTime").longValue()).isEqualTo(clock.millis());
        assertThat(snapshot.get("deadline").longValue()).isEqualTo(clock.millis() + 20_000);
        assertThat(snapshot.get("connected").get(0).booleanValue()).isTrue();
        assertThat(snapshot.get("connected").get(1).booleanValue()).isTrue();
        JsonNode piece = snapshot.get("sides").get(0).get(0);
        assertThat(piece.get("state").asString()).isEqualTo("ON_BOARD");
        assertThat(piece.get("node").intValue()).isEqualTo(1);
        assertThat(snapshot.get("sides").get(1).get(0).get("node").isNull()).isTrue();
        assertThat(snapshot.get("turn").get("throwsLeft").intValue()).isEqualTo(1);
        first.assertNone("SNAPSHOT");
        outsider.assertNone("SNAPSHOT");
    }

    @Test
    void 끝난_판의_상태_전체는_이긴_자리와_이유를_담는다() throws Exception {
        String id = UUID.randomUUID().toString();
        seeder.seed(
                new GameSession(
                        id,
                        List.of(a.id(), b.id()),
                        0,
                        Game.start(0),
                        clock.instant().truncatedTo(ChronoUnit.MILLIS).plusSeconds(20),
                        List.of(2, 0),
                        null));
        Client first = connect(games.get(id, a.id()), a, true);
        passDeadlineAndScan();
        first.next("ACTION");

        first.send("sync", "");

        JsonNode snapshot = first.next("SNAPSHOT");
        assertThat(snapshot.get("winnerSeat").intValue()).isEqualTo(1);
        assertThat(snapshot.get("endReason").asString()).isEqualTo("IDLE_FORFEIT");
        assertThat(snapshot.get("deadline").isNull()).isTrue();
    }

    @Test
    void 참가자가_아니거나_없는_판의_sync는_본인에게만_오류_메시지다() throws Exception {
        GameSession game = newGame();
        Client outsider = connect(game, c, false);
        Client player = connect(game, a, true);

        outsider.send("sync", "{}");

        JsonNode error = outsider.next("ERROR");
        assertThat(error.get("action").asString()).isEqualTo("SYNC");
        assertThat(error.get("error").get("code").asString()).isEqualTo("NOT_GAME_PLAYER");
        player.assertNone("ERROR");

        String missing = UUID.randomUUID().toString();
        outsider.raw.sendRaw(RawStompClient.send("/app/games/" + missing + "/sync", "{}"));
        JsonNode notFound = outsider.next("ERROR");
        assertThat(notFound.get("action").asString()).isEqualTo("SYNC");
        assertThat(notFound.get("error").get("code").asString()).isEqualTo("GAME_NOT_FOUND");
        assertThat(outsider.raw.isOpen()).isTrue();
    }

    @Test
    void 구독과_sync_사이에_온_행동은_상태_번호로_걸러_화면이_맞는다() throws Exception {
        GameSession game = newGame();
        Client viewer = connect(game, b, true);
        thrower.script(YutResult.DO);
        // 구독한 뒤 sync 전에 상대가 던졌다.
        games.throwSticks(game.gameId(), a.id(), 0);

        viewer.send("sync", "{}");

        // 행동의 방송은 sync 요청보다 먼저 도착해 있다.
        JsonNode action = viewer.next("ACTION");
        JsonNode snapshot = viewer.next("SNAPSHOT");
        assertThat(action.get("seq").longValue()).isEqualTo(1);
        assertThat(snapshot.get("seq").longValue()).isEqualTo(1);
        // 클라이언트 규칙: 스냅샷의 seq보다 큰 ACTION만 적용한다. 이 ACTION은 버려지고, 스냅샷이 이미 던진 결과를 담고 있다.
        assertThat(action.get("seq").longValue())
                .isLessThanOrEqualTo(snapshot.get("seq").longValue());
        assertThat(snapshot.get("turn").get("pending").get(0).asString()).isEqualTo("DO");
    }

    // ---- 방송 순서 ----

    @Test
    void 사람의_행동과_자동_행동을_빠르게_이어도_상태_번호_순서로_도착한다() throws Exception {
        GameSession game = newGame();
        Client first = connect(game, a, true);
        Client second = connect(game, b, true);
        thrower.script(YutResult.GAE, YutResult.GAE);

        first.send("throw", "{\"seq\":0}");
        awaitSeq(game.gameId(), 1);
        clock.advance(PAST_DEADLINE);
        scanner.scanOnce(); // 자리 0의 시간 초과: 자동 이동(seq 2)
        clock.advance(PAST_DEADLINE);
        scanner.scanOnce(); // 자리 1의 시간 초과: 자동 던지기(seq 3)

        for (Client client : List.of(first, second)) {
            List<Long> seqs = new ArrayList<>();
            List<Boolean> autos = new ArrayList<>();
            for (int i = 0; i < 3; i += 1) {
                JsonNode action = client.next("ACTION");
                seqs.add(action.get("seq").longValue());
                autos.add(action.get("auto").booleanValue());
            }
            assertThat(seqs).containsExactly(1L, 2L, 3L);
            assertThat(autos).containsExactly(false, true, true);
        }
    }
}
