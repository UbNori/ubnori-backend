package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.GameSession;
import com.ubnori.game.state.GameSessionService;
import com.ubnori.realtime.RawStompClient.Frame;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 구독·전송 허용 목록과 개인 메시지 길을 실제 서버로 확인한다. 연결 인증은 {@link StompConnectIntegrationTest}가 확인한다.
 *
 * <p>규칙에 어긋난 구독·전송은 ERROR 프레임을 받고 연결이 닫힌다(스프링은 ERROR 프레임을 보내면 연결을 닫는다). 그래서 거절 확인은 경우마다 새 연결로 한다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "ubnori.cors.allowed-origins=http://localhost:5173",
            // CI에서만 가끔 ERROR 프레임이 안 오는 사례의 원인을 찾기 위한 로그(실패 보고서에 남는다).
            "logging.level.org.springframework.web.socket.messaging=DEBUG"
        })
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StompDestinationIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final Duration QUIET = Duration.ofMillis(800);
    private static final String LOST_ERROR_FRAME = "ERROR 프레임이 오지 않았다";
    private static final int ATTEMPTS = 3;

    /** 던질 수 있는 검사 본문. */
    @FunctionalInterface
    private interface Check {
        void run() throws Exception;
    }

    /**
     * 거절 확인(ERROR 프레임을 받는 검사)을 새 연결로 최대 {@value #ATTEMPTS}번까지 해 본다.
     *
     * <p>CI(GitHub Actions)에서만 가끔(#25와 #26에서 합쳐 세 번) 서버가 거절하고 ERROR 프레임을 예외 없이 보내고 연결도 닫았는데 클라이언트가
     * 프레임을 하나도 못 받는 일이 있었다. 서버 로그로 거절과 전송 성공은 확인됐고, 로컬에서는 CPU 부하를 줘도 재현되지 않아 원인은 모른다. 프레임이 유실된 경우에만
     * 다시 해 보고(다른 실패는 바로 실패), 다시 한 경우는 표준 오류에 남긴다. 세 번 모두 유실되면 실패한다.
     */
    private static void retryIfErrorFrameLost(Check check) throws Exception {
        AssertionError last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                check.run();
                return;
            } catch (AssertionError e) {
                if (e.getMessage() == null || !e.getMessage().contains(LOST_ERROR_FRAME)) {
                    throw e;
                }
                last = e;
                System.err.println(
                        "[StompDestinationIntegrationTest] ERROR 프레임 유실, 다시 시도 "
                                + attempt
                                + "/"
                                + ATTEMPTS
                                + ": "
                                + e.getMessage());
            }
        }
        throw last;
    }

    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired GameSessionService games;
    @Autowired SimpMessagingTemplate template;

    /** 모든 테스트가 같이 쓰는 두 회원(가입은 느려서 한 번만 한다). 판과 연결은 테스트마다 새로 만든다. */
    private Member a;

    private Member b;

    @BeforeAll
    void createMembers() throws Exception {
        a = member();
        b = member();
    }

    private Member member() throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "wsd");
        jdbc.update(
                "UPDATE users SET role = ?, account_status = ? WHERE id = ?",
                Role.USER.name(),
                AccountStatus.ACTIVE.name(),
                member.id());
        return member;
    }

    private RawStompClient connected(Member member) throws Exception {
        RawStompClient client = RawStompClient.open(port, ORIGIN);
        client.sendRaw(RawStompClient.connect(member.accessToken()));
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        return client;
    }

    private GameSession game(Member first, Member second) {
        return games.create(List.of(first.id(), second.id()), 0);
    }

    private static void assertError(Frame frame, String code) {
        assertThat(frame).as(LOST_ERROR_FRAME).isNotNull();
        assertThat(frame.command()).isEqualTo("ERROR");
        assertThat(frame.header("message")).isEqualTo(code);
    }

    /** 구독이 자리 잡을 때까지(확인 응답이 없다) 보내기를 되풀이해서, 이 연결에 MESSAGE가 도착하면 돌려준다. */
    private static Frame awaitMessage(RawStompClient client, Runnable sender) throws Exception {
        for (int i = 0; i < 40; i++) {
            sender.run();
            Frame frame = client.nextWithin(Duration.ofMillis(150));
            // 판 토픽을 구독하면 서버가 접속 알림(PRESENCE)을 방송한다. 이 테스트가 확인하려는 메시지가 아니므로 건너뛴다.
            if (frame != null
                    && frame.command().equals("MESSAGE")
                    && !frame.body().startsWith("{\"type\":\"PRESENCE\"")) {
                return frame;
            }
        }
        return null;
    }

    /** 쌓인 프레임을 비운다. */
    private static void drain(RawStompClient client) throws Exception {
        while (client.nextWithin(Duration.ofMillis(300)) != null) {
            // 비운다
        }
    }

    @Test
    void 판_참가자_두_명은_구독해서_서버의_방송을_받는다() throws Exception {
        GameSession game = game(a, b);
        String topic = "/topic/games/" + game.gameId();

        try (RawStompClient ca = connected(a);
                RawStompClient cb = connected(b)) {
            ca.sendRaw(RawStompClient.subscribe(topic));
            cb.sendRaw(RawStompClient.subscribe(topic));

            Frame forA = awaitMessage(ca, () -> template.convertAndSend(topic, "방송"));
            Frame forB = awaitMessage(cb, () -> template.convertAndSend(topic, "방송"));

            assertThat(forA).isNotNull();
            assertThat(forA.body()).contains("방송");
            assertThat(forB).isNotNull();
            assertThat(forB.header("destination")).isEqualTo(topic);
        }
    }

    @Test
    void 비참가자는_NOT_GAME_PLAYER로_없는_판은_GAME_NOT_FOUND로_거절된다() throws Exception {
        Member outsider = member();
        GameSession game = game(a, b);

        retryIfErrorFrameLost(
                () -> {
                    try (RawStompClient client = connected(outsider)) {
                        client.sendRaw(RawStompClient.subscribe("/topic/games/" + game.gameId()));
                        assertError(client.next(), "NOT_GAME_PLAYER");
                        assertThat(client.awaitClose(RawStompClient.WAIT)).isNotNull();
                    }
                });
        retryIfErrorFrameLost(
                () -> {
                    try (RawStompClient client = connected(a)) {
                        client.sendRaw(
                                RawStompClient.subscribe(
                                        "/topic/games/00000000-0000-4000-8000-000000000000"));
                        assertError(client.next(), "GAME_NOT_FOUND");
                    }
                });
    }

    static Stream<String> 거절되는_구독_주소() {
        return Stream.of(
                "/topic/games/",
                "/topic/games/{id}/x",
                "/topic/games/{id}/",
                "/topic/games/*",
                "/topic/games/..",
                "/topic/games/../{id}",
                "/topic//games/{id}",
                "/topic/games//{id}",
                "/topic/games/not-a-uuid",
                "/topic/games/{ID}",
                "/TOPIC/games/{id}",
                "/topic/other",
                "/topic/games/{id}?x=1",
                "/topic/games/{id} ",
                "/queue/errors",
                "/queue/errors-userabc",
                "/user/{a}/queue/errors",
                "/user/queue/a/b",
                "/user/queue/",
                "/user/queue",
                "/user/queue/..",
                "/app/anything",
                "/ws");
    }

    @ParameterizedTest
    @MethodSource("거절되는_구독_주소")
    void 허용_목록_밖의_구독은_참가자여도_FORBIDDEN으로_거절된다(String template) throws Exception {
        GameSession game = game(a, b);
        String destination =
                template.replace("{id}", game.gameId())
                        .replace("{ID}", game.gameId().toUpperCase())
                        .replace("{a}", String.valueOf(a.id()));

        retryIfErrorFrameLost(
                () -> {
                    try (RawStompClient client = connected(a)) {
                        client.sendRaw(RawStompClient.subscribe(destination));

                        Frame frame = client.next();
                        assertThat(frame)
                                .as(
                                        LOST_ERROR_FRAME + ": 구독 주소=%s, 연결 열림=%s",
                                        destination,
                                        client.isOpen())
                                .isNotNull();
                        assertError(frame, "FORBIDDEN");
                        assertThat(client.awaitClose(RawStompClient.WAIT)).isNotNull();
                    }
                });
    }

    static Stream<String> 거절되는_전송_주소() {
        return Stream.of(
                "/topic/games/{id}",
                "/topic/anything",
                "/queue/errors",
                "/user/{b}/queue/errors",
                "/user/queue/errors",
                "/app",
                "/app/",
                "/app/anything",
                "/APP/x",
                "/app//x",
                "/app/../x",
                "/app/x y",
                "/application/x",
                // 대전 요청은 /app/games/{소문자 UUID}/(throw|move|emote|sync) 네 모양만 열려 있다.
                "/app/games/{id}",
                "/app/games/{id}/",
                "/app/games/{id}/other",
                "/app/games/{id}/throw/",
                "/app/games/{id}/throw/x",
                "/app/games/{id}/THROW",
                "/app/games/{id}/SYNC",
                "/app/games/{id}/sync/",
                "/app/games/{id}/sync/x",
                "/app/games/{ID}/throw",
                "/app/games/not-a-uuid/throw",
                "/app/games//throw",
                "/app/games/../throw",
                "/app/games/*/throw",
                "/app/games/{id}/throw?x=1",
                "/ws");
    }

    @ParameterizedTest
    @MethodSource("거절되는_전송_주소")
    void 클라이언트가_앱_주소_밖으로_보내면_FORBIDDEN으로_거절되고_구독자에게_가지_않는다(String template) throws Exception {
        GameSession game = game(a, b);
        String topic = "/topic/games/" + game.gameId();
        String destination =
                template.replace("{id}", game.gameId())
                        .replace("{ID}", game.gameId().toUpperCase())
                        .replace("{b}", String.valueOf(b.id()));

        retryIfErrorFrameLost(
                () -> {
                    try (RawStompClient listener = connected(a);
                            RawStompClient sender = connected(b)) {
                        listener.sendRaw(RawStompClient.subscribe(topic));
                        // 구독이 자리 잡은 것을 서버가 보내 본 방송으로 확인한다.
                        assertThat(
                                        awaitMessage(
                                                listener,
                                                () -> template().convertAndSend(topic, "준비")))
                                .isNotNull();
                        drain(listener);

                        sender.sendRaw(RawStompClient.send(destination, "가짜 이벤트"));

                        assertError(sender.next(), "FORBIDDEN");
                        assertThat(listener.nextWithin(QUIET)).isNull();
                    }
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"throw", "move", "emote", "sync"})
    void 대전_요청_주소로의_전송은_인증된_연결에서_ERROR_없이_통과한다(String action) throws Exception {
        GameSession game = game(a, b);

        try (RawStompClient client = connected(a)) {
            // 본문이 틀려서 처리기가 거절하지만, 그것은 개인 오류 길로 가는 일이고 ERROR 프레임도 연결 종료도 없다.
            client.sendRaw(RawStompClient.send("/app/games/" + game.gameId() + "/" + action, "{}"));

            assertThat(client.nextWithin(QUIET)).isNull();
            assertThat(client.isOpen()).isTrue();
        }
    }

    @Test
    void 개인_메시지는_그_회원의_모든_연결에만_가고_다른_회원에게는_가지_않는다() throws Exception {

        try (RawStompClient a1 = connected(a);
                RawStompClient a2 = connected(a);
                RawStompClient cb = connected(b)) {
            for (RawStompClient client : List.of(a1, a2, cb)) {
                client.sendRaw(RawStompClient.subscribe("/user/queue/errors"));
            }
            // 구독이 자리 잡을 때까지 각자에게 보내 본다.
            assertThat(awaitMessage(a1, toUser(a, "준비"))).isNotNull();
            assertThat(awaitMessage(a2, toUser(a, "준비"))).isNotNull();
            assertThat(awaitMessage(cb, toUser(b, "준비"))).isNotNull();
            drain(a1);
            drain(a2);
            drain(cb);

            toUser(a, "A에게만").run();

            Frame first = a1.next();
            Frame second = a2.next();
            assertThat(first.command()).isEqualTo("MESSAGE");
            assertThat(first.body()).contains("A에게만");
            assertThat(second.command()).isEqualTo("MESSAGE");
            assertThat(second.body()).contains("A에게만");
            assertThat(cb.nextWithin(QUIET)).isNull();
        }
    }

    private Runnable toUser(Member member, String payload) {
        return () ->
                template.convertAndSendToUser(
                        String.valueOf(member.id()), "/queue/errors", payload);
    }

    private SimpMessagingTemplate template() {
        return template;
    }
}
