package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.engine.Game;
import com.ubnori.game.engine.Piece;
import com.ubnori.game.engine.PieceState;
import com.ubnori.game.engine.Side;
import com.ubnori.game.engine.Turn;
import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.GameSeeder;
import com.ubnori.game.state.GameSeederConfig;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.game.state.TestClock;
import com.ubnori.game.state.TestClockConfig;
import com.ubnori.realtime.RawStompClient.Frame;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
 * 대전 이벤트(던지기·이동·이모티콘)를 실제 서버로 확인한다. 던지기 결과는 {@link ScriptedThrower}로 정해 준다.
 *
 * <p>각 테스트는 새 판을 만든다. 회원은 가입이 느려 한 번만 만든다(a·b는 참가자, c는 참가자가 아닌 사람).
 */
@ExtendWith(OutputCaptureExtension.class)
@Import({
    TestcontainersConfiguration.class,
    ScriptedThrower.Config.class,
    GameSeederConfig.class,
    TestClockConfig.class
})
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "ubnori.cors.allowed-origins=http://localhost:5173",
            "ubnori.game.emote.cooldown=700ms"
        })
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GameEventIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final String ERRORS = "/user/queue/errors";
    private static final Duration QUIET = Duration.ofMillis(600);

    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired GameSessionService games;
    @Autowired GameSeeder seeder;
    @Autowired ScriptedThrower thrower;
    @Autowired TestClock clock;
    @Autowired SimpMessagingTemplate template;

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Room> rooms = new ArrayList<>();

    private Member a;
    private Member b;
    private Member c;

    @BeforeAll
    void createMembers() throws Exception {
        a = member();
        b = member();
        c = member();
    }

    @AfterEach
    void closeRooms() throws Exception {
        for (Room room : rooms) {
            room.close();
        }
        rooms.clear();
        thrower.clear();
    }

    private Member member() throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "gev");
        jdbc.update(
                "UPDATE users SET role = ?, account_status = ? WHERE id = ?",
                Role.USER.name(),
                AccountStatus.ACTIVE.name(),
                member.id());
        return member;
    }

    private GameSession newGame(Member first, Member second) {
        return games.create(List.of(first.id(), second.id()), 0);
    }

    private Room room(GameSession game, Member... connections) throws Exception {
        Room room = new Room(game, List.of(connections));
        rooms.add(room);
        return room;
    }

    /** 한 판에 연결한 클라이언트들. 연결마다 판 방송과 개인 오류 길을 구독하고, 구독이 자리 잡을 때까지 기다린다. */
    private final class Room implements AutoCloseable {

        final String gameId;
        final String topic;
        GameSession game;
        final List<Member> members;
        final List<RawStompClient> clients = new ArrayList<>();

        Room(GameSession game, List<Member> members) throws Exception {
            this.gameId = game.gameId();
            this.topic = "/topic/games/" + gameId;
            this.members = members;
            for (Member member : members) {
                RawStompClient client = RawStompClient.open(port, ORIGIN);
                client.sendRaw(RawStompClient.connect(member.accessToken()));
                assertThat(client.next().command()).isEqualTo("CONNECTED");
                // 참가자가 아닌 사람은 판 방송을 구독할 수 없다(연결이 닫힌다). 개인 오류 길만 구독한다.
                if (game.playerIds().contains(member.id())) {
                    client.sendRaw(RawStompClient.subscribe(topic));
                }
                client.sendRaw(RawStompClient.subscribe(ERRORS));
                clients.add(client);
            }
            this.game = game;
            awaitSubscribed();
        }

        /** 구독은 확인 응답이 없어서, 서버가 보내 본 메시지가 모든 연결의 두 길에 도착할 때까지 되풀이한다. */
        private void awaitSubscribed() throws Exception {
            boolean[][] seen = new boolean[clients.size()][2];
            for (int i = 0; i < clients.size(); i++) {
                seen[i][0] = !game.playerIds().contains(members.get(i).id());
            }
            for (int round = 0; round < 60 && !allSeen(seen); round++) {
                template.convertAndSend(topic, "PROBE");
                for (Member member : members.stream().distinct().toList()) {
                    template.convertAndSendToUser(
                            String.valueOf(member.id()), "/queue/errors", "PROBE");
                }
                for (int i = 0; i < clients.size(); i++) {
                    Frame frame;
                    while ((frame = clients.get(i).nextWithin(Duration.ofMillis(60))) != null) {
                        if (topic.equals(frame.header("destination"))) {
                            seen[i][0] = true;
                        } else if (ERRORS.equals(frame.header("destination"))) {
                            seen[i][1] = true;
                        }
                    }
                }
            }
            assertThat(allSeen(seen)).as("구독이 자리 잡았다").isTrue();
            for (RawStompClient client : clients) {
                while (client.nextWithin(Duration.ofMillis(300)) != null) {
                    // 남은 확인용 메시지를 비운다
                }
            }
        }

        private boolean allSeen(boolean[][] seen) {
            for (boolean[] row : seen) {
                if (!row[0] || !row[1]) {
                    return false;
                }
            }
            return true;
        }

        void send(int client, String action, String body) throws Exception {
            clients.get(client)
                    .sendRaw(RawStompClient.send("/app/games/" + gameId + "/" + action, body));
        }

        /** 다음 MESSAGE 프레임(없으면 실패). */
        Frame message(int client) throws Exception {
            Frame frame = clients.get(client).next();
            assertThat(frame).as("연결 %d가 받을 메시지", client).isNotNull();
            assertThat(frame.command()).isEqualTo("MESSAGE");
            return frame;
        }

        JsonNode json(int client) throws Exception {
            return GameEventIntegrationTest.this.json.readTree(message(client).body());
        }

        /** 이 연결들에는 아무것도 오지 않는다. */
        void assertQuiet(int... indexes) throws Exception {
            for (int index : indexes) {
                Frame frame = clients.get(index).nextWithin(QUIET);
                assertThat(frame == null ? null : frame.body())
                        .as("연결 %d는 아무것도 받지 않는다", index)
                        .isNull();
            }
        }

        /** 요청한 연결만 이 오류를 받는다. 오류는 {@code /user/queue/errors}로만 오고 연결은 열려 있다. */
        void assertErrorOnlyTo(int sender, String action, String code, int... others)
                throws Exception {
            Frame frame = message(sender);
            assertThat(frame.header("destination")).isEqualTo(ERRORS);
            JsonNode error = GameEventIntegrationTest.this.json.readTree(frame.body());
            assertThat(error.get("type").stringValue()).isEqualTo("ERROR");
            assertThat(error.get("action").stringValue()).isEqualTo(action);
            assertThat(error.get("error").get("code").stringValue()).isEqualTo(code);
            assertThat(error.get("gameId").stringValue()).isEqualTo(gameId);
            assertQuiet(others);
            assertThat(clients.get(sender).isOpen()).as("오류가 나도 연결은 열려 있다").isTrue();
        }

        @Override
        public void close() throws Exception {
            for (RawStompClient client : clients) {
                client.close();
            }
        }
    }

    // ---- 던지기·이동의 흐름 ----

    @Test
    void 던지기와_이동의_결과를_두_참가자가_행동마다_메시지_하나로_받는다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b);
        String id = game.gameId();

        thrower.script(YutResult.DO);
        room.send(0, "throw", "{\"seq\":0}");
        String thrown =
                "{\"type\":\"ACTION\",\"gameId\":\""
                        + id
                        + "\",\"seq\":1,\"deadline\":"
                        + (clock.millis() + 20_000)
                        + ",\"serverTime\":"
                        + clock.millis()
                        + ",\"auto\":false,\"events\":[{\"type\":\"THROWN\",\"seat\":0,"
                        + "\"result\":\"DO\",\"turn\":{\"pending\":[\"DO\"],\"throwsLeft\":0,"
                        + "\"bonusThrows\":0}}]}";
        assertThat(room.message(0).body()).isEqualTo(thrown);
        assertThat(room.message(1).body()).isEqualTo(thrown);
        room.assertQuiet(0, 1);

        room.send(0, "move", "{\"seq\":1,\"result\":\"DO\",\"pieceId\":0}");
        String moved =
                "{\"type\":\"ACTION\",\"gameId\":\""
                        + id
                        + "\",\"seq\":2,\"deadline\":"
                        + (clock.millis() + 20_000)
                        + ",\"serverTime\":"
                        + clock.millis()
                        + ",\"auto\":false,\"events\":[{\"type\":\"MOVED\",\"seat\":0,"
                        + "\"step\":{\"pieceIds\":[0],\"result\":\"DO\",\"from\":0,\"path\":[1],"
                        + "\"to\":1,\"finished\":false,\"returnedToWaiting\":false,"
                        + "\"stackedWith\":[]},\"turn\":{\"pending\":[],\"throwsLeft\":0,"
                        + "\"bonusThrows\":0}},{\"type\":\"TURN_CHANGED\",\"seat\":1}]}";
        assertThat(room.message(0).body()).isEqualTo(moved);
        assertThat(room.message(1).body()).isEqualTo(moved);
        room.assertQuiet(0, 1);
    }

    @Test
    void 상대_말을_잡으면_이동과_잡기가_한_메시지에_순서대로_오고_차례는_안_넘어간다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b);
        thrower.script(YutResult.DO, YutResult.DO);

        room.send(0, "throw", "{\"seq\":0}");
        room.json(0);
        room.json(1);
        room.send(0, "move", "{\"seq\":1,\"result\":\"DO\",\"pieceId\":0}");
        room.json(0);
        room.json(1);
        room.send(1, "throw", "{\"seq\":2}");
        room.json(0);
        room.json(1);
        room.send(1, "move", "{\"seq\":3,\"result\":\"DO\",\"pieceId\":0}");

        for (int client : new int[] {0, 1}) {
            JsonNode action = room.json(client);
            assertThat(action.get("seq").longValue()).isEqualTo(4);
            List<String> types = new ArrayList<>();
            action.get("events").forEach(event -> types.add(event.get("type").stringValue()));
            assertThat(types).containsExactly("MOVED", "CAPTURED");
            JsonNode captured = action.get("events").get(1);
            assertThat(captured.get("seat").intValue()).isEqualTo(1);
            assertThat(captured.get("capturedSeat").intValue()).isEqualTo(0);
            assertThat(captured.get("pieceIds").get(0).intValue()).isEqualTo(0);
            assertThat(captured.get("node").intValue()).isEqualTo(1);
            // 추가 던지기가 생겨 차례가 넘어가지 않는다.
            assertThat(action.get("events").get(0).get("turn").get("throwsLeft").intValue())
                    .isEqualTo(1);
        }
    }

    @Test
    void 마지막_말이_날면_졸업까지_한_메시지에_순서대로_오고_끝난_판에는_던질_수_없다() throws Exception {
        Piece done0 = new Piece(0, PieceState.FINISHED, List.of());
        Piece done1 = new Piece(1, PieceState.FINISHED, List.of());
        Piece done2 = new Piece(2, PieceState.FINISHED, List.of());
        Piece last = new Piece(3, PieceState.ON_BOARD, List.of(0, 19));
        Game nearEnd =
                new Game(
                        List.of(new Side(List.of(done0, done1, done2, last)), Side.initial()),
                        0,
                        Turn.start(),
                        null);
        String gameId = UUID.randomUUID().toString();
        seeder.seed(new GameSession(gameId, List.of(a.id(), b.id()), 5, nearEnd));
        Room room = room(games.get(gameId, a.id()), a, b);

        thrower.script(YutResult.DO);
        room.send(0, "throw", "{\"seq\":5}");
        room.json(0);
        room.json(1);
        room.send(0, "move", "{\"seq\":6,\"result\":\"DO\",\"pieceId\":3}");

        for (int client : new int[] {0, 1}) {
            JsonNode action = room.json(client);
            assertThat(action.get("seq").longValue()).isEqualTo(7);
            List<String> types = new ArrayList<>();
            action.get("events").forEach(event -> types.add(event.get("type").stringValue()));
            assertThat(types).containsExactly("MOVED", "GRADE_UP", "GAME_OVER");
            JsonNode gradeUp = action.get("events").get(1);
            assertThat(gradeUp.get("grade").intValue()).isEqualTo(4);
            assertThat(gradeUp.get("graduated").booleanValue()).isTrue();
            assertThat(action.get("events").get(2).get("winnerSeat").intValue()).isEqualTo(0);
        }

        room.send(0, "throw", "{\"seq\":7}");
        room.assertErrorOnlyTo(0, "THROW", "GAME_OVER", 1);
    }

    // ---- 거절: 요청한 사람에게만, 연결은 유지, 상태는 그대로 ----

    @Test
    void 차례가_아닌_사람의_던지기는_본인에게만_거절되고_이어서_올바른_요청이_처리된다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b);

        room.send(1, "throw", "{\"seq\":0}");
        room.assertErrorOnlyTo(1, "THROW", "NOT_YOUR_TURN", 0);

        thrower.script(YutResult.GAE);
        room.send(0, "throw", "{\"seq\":0}");
        assertThat(room.json(0).get("seq").longValue()).isEqualTo(1);
        assertThat(room.json(1).get("seq").longValue()).isEqualTo(1);
    }

    @Test
    void 던지기도_오래된_상태_번호면_다시_던질_수_있는_차례라도_거절되고_아무것도_바뀌지_않는다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b);

        // 윷이 나오면 같은 사람이 이어서 던질 수 있다.
        thrower.script(YutResult.YUT);
        room.send(0, "throw", "{\"seq\":0}");
        room.json(0);
        room.json(1);

        // 번호 0은 이미 지난 상태다. 던질 수 있는 차례여도 거절되어야 한다.
        thrower.script(YutResult.GAE);
        room.send(0, "throw", "{\"seq\":0}");
        room.assertErrorOnlyTo(0, "THROW", "GAME_STATE_STALE", 1);
        assertThat(games.get(game.gameId(), a.id()).seq()).isEqualTo(1);

        // 올바른 번호로는 같은 던지기가 된다.
        room.send(0, "throw", "{\"seq\":1}");
        assertThat(room.json(0).get("seq").longValue()).isEqualTo(2);
    }

    @Test
    void 규칙에_어긋난_요청은_사유_코드로_본인에게만_거절된다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b);

        // 던지기 전에 이동
        room.send(0, "move", "{\"seq\":0,\"result\":\"DO\",\"pieceId\":0}");
        room.assertErrorOnlyTo(0, "MOVE", "NOT_MOVE_PHASE", 1);

        thrower.script(YutResult.DO);
        room.send(0, "throw", "{\"seq\":0}");
        room.json(0);
        room.json(1);

        // 쌓인 결과가 있을 때 또 던지기
        room.send(0, "throw", "{\"seq\":1}");
        room.assertErrorOnlyTo(0, "THROW", "NOT_THROW_PHASE", 1);
        // 쌓이지 않은 결과
        room.send(0, "move", "{\"seq\":1,\"result\":\"GAE\",\"pieceId\":0}");
        room.assertErrorOnlyTo(0, "MOVE", "RESULT_NOT_PENDING", 1);
        // 없는 말 번호
        room.send(0, "move", "{\"seq\":1,\"result\":\"DO\",\"pieceId\":4}");
        room.assertErrorOnlyTo(0, "MOVE", "PIECE_CANNOT_MOVE", 1);
        room.send(0, "move", "{\"seq\":1,\"result\":\"DO\",\"pieceId\":-1}");
        room.assertErrorOnlyTo(0, "MOVE", "PIECE_CANNOT_MOVE", 1);
        // 오래된 상태 번호
        room.send(0, "move", "{\"seq\":0,\"result\":\"DO\",\"pieceId\":0}");
        room.assertErrorOnlyTo(0, "MOVE", "GAME_STATE_STALE", 1);

        // 거절된 요청들은 아무것도 바꾸지 않았다.
        assertThat(games.get(game.gameId(), a.id()).seq()).isEqualTo(1);
        room.send(0, "move", "{\"seq\":1,\"result\":\"DO\",\"pieceId\":0}");
        assertThat(room.json(0).get("seq").longValue()).isEqualTo(2);
    }

    @Test
    void 없는_판은_GAME_NOT_FOUND이고_참가자가_아니면_NOT_GAME_PLAYER로_본인에게만_거절된다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b, c);

        room.send(2, "throw", "{\"seq\":0}");
        room.assertErrorOnlyTo(2, "THROW", "NOT_GAME_PLAYER", 0, 1);
        assertThat(games.get(game.gameId(), a.id()).seq()).isZero();

        String missing = UUID.randomUUID().toString();
        room.clients
                .get(0)
                .sendRaw(RawStompClient.send("/app/games/" + missing + "/throw", "{\"seq\":0}"));
        Frame frame = room.message(0);
        JsonNode error = json.readTree(frame.body());
        assertThat(error.get("error").get("code").stringValue()).isEqualTo("GAME_NOT_FOUND");
        assertThat(error.get("gameId").stringValue()).isEqualTo(missing);
    }

    @Test
    void 연결한_뒤_정지된_회원의_요청은_거절되고_판은_그대로다() throws Exception {
        Member d = member();
        GameSession game = newGame(d, b);
        Room room = room(game, d, b);

        jdbc.update(
                "UPDATE users SET account_status = ? WHERE id = ?",
                AccountStatus.SUSPENDED.name(),
                d.id());

        room.send(0, "throw", "{\"seq\":0}");
        room.assertErrorOnlyTo(0, "THROW", "ACCOUNT_SUSPENDED", 1);
        assertThat(games.get(game.gameId(), b.id()).seq()).isZero();
    }

    // ---- 이상한 본문 ----

    @Test
    void 이상한_본문은_모두_INVALID_INPUT이고_연결과_판은_멀쩡하며_본문은_로그에_남지_않는다(CapturedOutput output)
            throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b);
        String secret = "SECRET-BODY-TOKEN";

        String[][] cases = {
            {"throw", ""},
            {"throw", "null"},
            {"throw", "[]"},
            {"throw", "{}"},
            {"throw", "{\"seq\":\"x\"}"},
            {"throw", "{\"seq\":null}"},
            {"throw", "{\"seq\":1.5}"},
            {"throw", "{\"seq\":99999999999999999999}"},
            {"throw", "{\"seq\":0"},
            {"throw", secret},
            {"throw", "{\"seq\":0,\"x\":\"" + secret + "\""},
            {"move", "{\"seq\":0}"},
            {"move", "{\"seq\":0,\"result\":\"DO\"}"},
            {"move", "{\"seq\":0,\"pieceId\":0}"},
            {"move", "{\"seq\":0,\"result\":\"WRONG\",\"pieceId\":0}"},
            {"move", "{\"seq\":0,\"result\":1,\"pieceId\":0}"},
            {"move", "{\"seq\":0,\"result\":\"DO\",\"pieceId\":2147483648}"},
            {"move", "{\"seq\":0,\"result\":\"DO\",\"pieceId\":\"0\"}"},
            {"emote", "{}"},
            {"emote", "{\"emote\":\"nope\"}"},
            {"emote", "{\"emote\":5}"},
            {"emote", "{\"emote\":null}"},
            {"emote", "{\"emote\":\"gg\"}"},
        };
        for (String[] bad : cases) {
            room.send(0, bad[0], bad[1]);
            Frame frame = room.clients.get(0).next();
            assertThat(frame).as("응답이 와야 한다: %s %s", bad[0], bad[1]).isNotNull();
            JsonNode error = json.readTree(frame.body());
            assertThat(error.get("error").get("code").stringValue())
                    .as("%s %s", bad[0], bad[1])
                    .isEqualTo("INVALID_INPUT");
            assertThat(error.get("action").stringValue()).isEqualTo(bad[0].toUpperCase());
        }
        room.assertQuiet(1);

        // 어떤 판도 바뀌지 않았고(새 판에서 seq 없이 던져도 던져지지 않았다), 연결은 멀쩡하다.
        assertThat(games.get(game.gameId(), a.id()).seq()).isZero();
        thrower.script(YutResult.DO);
        room.send(0, "throw", "{\"seq\":0}");
        assertThat(room.json(0).get("seq").longValue()).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(secret);
    }

    // ---- 같은 요청 두 번 ----

    @Test
    void 같은_요청을_두_탭에서_동시에_보내도_한_번만_반영된다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, a, b);
        thrower.script(YutResult.DO, YutResult.DO);

        CountDownLatch go = new CountDownLatch(1);
        CompletableFuture<Void> first =
                CompletableFuture.runAsync(() -> sendAfter(go, room, 0, "{\"seq\":0}"));
        CompletableFuture<Void> second =
                CompletableFuture.runAsync(() -> sendAfter(go, room, 1, "{\"seq\":0}"));
        go.countDown();
        first.get();
        second.get();

        // 모든 연결이 방송을 정확히 한 번 받는다.
        for (int client : new int[] {0, 1, 2}) {
            JsonNode action = room.json(client);
            assertThat(action.get("type").stringValue()).isEqualTo("ACTION");
            assertThat(action.get("seq").longValue()).isEqualTo(1);
        }
        // 진 쪽의 오류는 요청한 회원의 연결(탭 두 개)에만 간다.
        for (int client : new int[] {0, 1}) {
            JsonNode error = room.json(client);
            assertThat(error.get("type").stringValue()).isEqualTo("ERROR");
            assertThat(error.get("error").get("code").stringValue())
                    .isIn("GAME_STATE_STALE", "GAME_BUSY");
        }
        room.assertQuiet(0, 1, 2);
        assertThat(games.get(game.gameId(), a.id()).seq()).isEqualTo(1);
    }

    private static void sendAfter(CountDownLatch go, Room room, int client, String body) {
        try {
            go.await();
            room.send(client, "throw", body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- 이모티콘 ----

    @Test
    void 이모티콘은_두_참가자에게_가고_상태_번호를_올리지_않으며_쿨다운이_있다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b);
        String expected =
                "{\"type\":\"EMOTED\",\"gameId\":\""
                        + game.gameId()
                        + "\",\"seat\":0,\"emote\":\"GG\"}";

        room.send(0, "emote", "{\"emote\":\"GG\"}");
        assertThat(room.message(0).body()).isEqualTo(expected);
        assertThat(room.message(1).body()).isEqualTo(expected);

        // 쿨다운 안의 두 번째는 보낸 사람에게만 거절된다.
        room.send(0, "emote", "{\"emote\":\"NICE\"}");
        room.assertErrorOnlyTo(0, "EMOTE", "EMOTE_COOLDOWN", 1);

        // 쿨다운은 회원별이다: 상대는 바로 보낼 수 있다.
        room.send(1, "emote", "{\"emote\":\"WOW\"}");
        JsonNode fromB = room.json(1);
        room.json(0);
        assertThat(fromB.get("seat").intValue()).isEqualTo(1);
        // 이모티콘 방송에는 상태 번호가 없다: 클라이언트의 순서 처리(ACTION의 seq)와 섞이지 않게 한다.
        assertThat(fromB.has("seq")).isFalse();

        // 쿨다운이 지나면 다시 보낼 수 있다.
        Thread.sleep(900);
        room.send(0, "emote", "{\"emote\":\"CHEER\"}");
        assertThat(room.json(0).get("emote").stringValue()).isEqualTo("CHEER");
        room.json(1);

        // 이모티콘은 판 상태를 바꾸지 않아, 같은 번호로 던질 수 있다.
        thrower.script(YutResult.DO);
        room.send(0, "throw", "{\"seq\":0}");
        assertThat(room.json(0).get("seq").longValue()).isEqualTo(1);
    }

    @Test
    void 참가자가_아니면_이모티콘이_거절되고_쿨다운_키도_만들어지지_않는다() throws Exception {
        GameSession game = newGame(a, b);
        Room room = room(game, a, b, c);

        room.send(2, "emote", "{\"emote\":\"GG\"}");

        // 쿨다운은 짧아서(테스트 설정 700ms) 조용함을 기다리는 사이 키가 사라진다. 오류를 받자마자 확인한다.
        room.assertErrorOnlyTo(2, "EMOTE", "NOT_GAME_PLAYER");
        assertThat(redis.hasKey(EmoteCooldown.key(game.gameId(), c.id()))).isFalse();
        room.assertQuiet(0, 1);
    }
}
