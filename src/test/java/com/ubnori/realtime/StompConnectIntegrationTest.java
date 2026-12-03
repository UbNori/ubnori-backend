package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.realtime.RawStompClient.Frame;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.CloseStatus;

/**
 * 실제 서버를 띄워(무작위 포트) STOMP CONNECT 인증을 확인한다. 서버 스레드는 테스트 트랜잭션을 볼 수 없어서 {@code @Transactional}을 쓰지
 * 않고, 회원은 이메일이 겹치지 않게 새로 만든다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "ubnori.cors.allowed-origins=http://localhost:5173",
            "ubnori.websocket.connect-timeout=2s"
        })
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class StompConnectIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";

    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtEncoder jwtEncoder;

    /** 가입·로그인해 토큰을 받은 뒤 DB에서 역할과 상태를 바꾼다(정지 계정은 로그인할 수 없어서 로그인 뒤에 바꾼다). */
    private Member member(Role role, AccountStatus status) throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "ws");
        jdbc.update(
                "UPDATE users SET role = ?, account_status = ? WHERE id = ?",
                role.name(),
                status.name(),
                member.id());
        return member;
    }

    private RawStompClient open() throws Exception {
        return RawStompClient.open(port, ORIGIN);
    }

    private static void assertError(Frame frame, String code) {
        assertThat(frame).isNotNull();
        assertThat(frame.command()).isEqualTo("ERROR");
        assertThat(frame.header("message")).isEqualTo(code);
        assertThat(frame.body())
                .contains("\"success\":false")
                .contains("\"code\":\"" + code + "\"");
    }

    @ParameterizedTest
    @CsvSource({"USER", "ADMIN"})
    void ACTIVE_일반_회원과_관리자는_연결되고_사용자_이름이_회원_번호다(Role role) throws Exception {
        Member member = member(role, AccountStatus.ACTIVE);

        try (RawStompClient client = open()) {
            client.sendRaw(RawStompClient.connect(member.accessToken()));
            Frame connected = client.next();

            assertThat(connected.command()).isEqualTo("CONNECTED");
            assertThat(connected.header("user-name")).isEqualTo(String.valueOf(member.id()));
            assertThat(connected.header("heart-beat")).isEqualTo("10000,10000");
        }
    }

    @Test
    void STOMP_명령으로도_같은_확인을_거친다() throws Exception {
        Member member = member(Role.USER, AccountStatus.ACTIVE);

        try (RawStompClient ok = open();
                RawStompClient bad = open()) {
            ok.sendRaw(
                    RawStompClient.connect(member.accessToken()).replaceFirst("^CONNECT", "STOMP"));
            assertThat(ok.next().command()).isEqualTo("CONNECTED");

            bad.sendRaw(RawStompClient.connect("not-a-token").replaceFirst("^CONNECT", "STOMP"));
            assertError(bad.next(), "UNAUTHORIZED");
        }
    }

    @ParameterizedTest
    @CsvSource({
        "ACTIVE,UNAUTHORIZED,NONE",
        "ACTIVE,UNAUTHORIZED,FORGED",
        "ACTIVE,UNAUTHORIZED,EXPIRED",
        "SUSPENDED,ACCOUNT_SUSPENDED,VALID",
        "PENDING_VERIFICATION,VERIFICATION_REQUIRED,VALID",
        "UNDER_REVIEW,VERIFICATION_REQUIRED,VALID",
        "REJECTED,VERIFICATION_REQUIRED,VALID"
    })
    void 확인에_실패하면_코드를_담은_ERROR_뒤에_연결이_닫힌다(
            AccountStatus status, String expectedCode, String tokenKind) throws Exception {
        Member member = member(Role.USER, status);
        String token =
                switch (tokenKind) {
                    case "NONE" -> null;
                    case "FORGED" -> forge(member.accessToken());
                    case "EXPIRED" -> expiredToken(member.id());
                    default -> member.accessToken();
                };

        try (RawStompClient client = open()) {
            client.sendRaw(RawStompClient.connect(token));

            assertError(client.next(), expectedCode);
            assertThat(client.awaitClose(RawStompClient.WAIT)).isNotNull();
        }
    }

    @Test
    void 허용_목록에_없는_출처의_접속은_거절된다() {
        assertThatThrownBy(() -> RawStompClient.open(port, "http://evil.example"))
                .hasStackTraceContaining("403");
    }

    @Test
    void CONNECT_없이_보낸_구독과_전송은_UNAUTHORIZED로_거절되고_연결이_닫힌다() throws Exception {
        for (String frame :
                new String[] {
                    RawStompClient.subscribe("/topic/games/x"),
                    RawStompClient.send("/app/anything", "hi")
                }) {
            try (RawStompClient client = open()) {
                client.sendRaw(frame);

                assertError(client.next(), "UNAUTHORIZED");
                assertThat(client.awaitClose(RawStompClient.WAIT)).isNotNull();
            }
        }
    }

    @Test
    void 제한_시간_안에_인증하지_않은_연결은_끊기고_인증한_연결은_유지된다() throws Exception {
        Member member = member(Role.USER, AccountStatus.ACTIVE);

        try (RawStompClient idle = open();
                RawStompClient authed = open()) {
            authed.sendRaw(RawStompClient.connect(member.accessToken()));
            assertThat(authed.next().command()).isEqualTo("CONNECTED");

            // 제한 시간은 2초다. 아무것도 안 한 연결은 그 뒤에 끊긴다.
            CloseStatus status = idle.awaitClose(Duration.ofSeconds(6));
            assertThat(status).isNotNull();
            // 인증한 연결은 제한 시간이 지난 뒤에도 끊기지 않는다(점검이 끝나도록 잠시 더 기다려 본다).
            assertThat(authed.awaitClose(Duration.ofSeconds(2))).isNull();
            assertThat(authed.isOpen()).isTrue();
        }
    }

    @Test
    void 인증한_연결의_두_번째_CONNECT는_사용자를_바꾸지_못하고_거절된다() throws Exception {
        Member first = member(Role.USER, AccountStatus.ACTIVE);
        Member second = member(Role.USER, AccountStatus.ACTIVE);

        try (RawStompClient client = open()) {
            client.sendRaw(RawStompClient.connect(first.accessToken()));
            assertThat(client.next().header("user-name")).isEqualTo(String.valueOf(first.id()));

            client.sendRaw(RawStompClient.connect(second.accessToken()));

            Frame error = client.next();
            assertThat(error.command()).isEqualTo("ERROR");
            assertThat(client.awaitClose(RawStompClient.WAIT)).isNotNull();
        }
    }

    @Test
    void 클라이언트가_보낸_헤더로는_사용자를_바꿀_수_없다() throws Exception {
        Member member = member(Role.USER, AccountStatus.ACTIVE);

        try (RawStompClient client = open()) {
            client.sendRaw(
                    RawStompClient.connect(
                            member.accessToken(),
                            "user-name:999999",
                            "login:evil",
                            "simpUser:999999",
                            "Authorization:Bearer " + "x".repeat(20)));

            Frame connected = client.next();
            assertThat(connected.command()).isEqualTo("CONNECTED");
            assertThat(connected.header("user-name")).isEqualTo(String.valueOf(member.id()));
        }
    }

    @Test
    void 실패한_CONNECT의_프레임과_서버_로그에_토큰이_남지_않는다(CapturedOutput output) throws Exception {
        Member member = member(Role.USER, AccountStatus.ACTIVE);
        String forged = forge(member.accessToken());
        String signature = forged.substring(forged.lastIndexOf('.') + 1);

        try (RawStompClient client = open()) {
            client.sendRaw(RawStompClient.connect(forged));
            Frame error = client.next();

            assertError(error, "UNAUTHORIZED");
            assertThat(error.headers().toString()).doesNotContain(signature);
            assertThat(error.body()).doesNotContain(signature);
            client.awaitClose(RawStompClient.WAIT);
        }

        assertThat(output.getAll()).doesNotContain(forged).doesNotContain(signature);
    }

    @Test
    void 허용_목록에_없는_구독과_전송은_연결된_뒤에도_FORBIDDEN으로_거절된다() throws Exception {
        Member member = member(Role.USER, AccountStatus.ACTIVE);

        // 주소별 허용 규칙은 StompDestinationIntegrationTest가 자세히 확인한다.
        for (String frame :
                new String[] {
                    RawStompClient.subscribe("/topic/anything"),
                    RawStompClient.send("/topic/anything", "hi")
                }) {
            try (RawStompClient client = open()) {
                client.sendRaw(RawStompClient.connect(member.accessToken()));
                assertThat(client.next().command()).isEqualTo("CONNECTED");

                client.sendRaw(frame);

                assertError(client.next(), "FORBIDDEN");
            }
        }
    }

    @Test
    void 메시지_크기_한도를_넘으면_연결이_닫힌다() throws Exception {
        Member member = member(Role.USER, AccountStatus.ACTIVE);

        try (RawStompClient client = open()) {
            client.sendRaw(RawStompClient.connect(member.accessToken()));
            assertThat(client.next().command()).isEqualTo("CONNECTED");

            try {
                client.sendRaw(RawStompClient.send("/app/anything", "a".repeat(200 * 1024)));
            } catch (Exception expected) {
                // 서버가 한도를 넘는 메시지를 받는 도중에 연결을 닫을 수 있다.
            }

            assertThat(client.awaitClose(RawStompClient.WAIT)).isNotNull();
        }
    }

    /** 올바른 서명 키로 만들었지만 이미 만료된 토큰. */
    private String expiredToken(long userId) {
        Instant now = Instant.now();
        JwtClaimsSet claims =
                JwtClaimsSet.builder()
                        .issuer("ubnori")
                        .subject(String.valueOf(userId))
                        .issuedAt(now.minusSeconds(7200))
                        .expiresAt(now.minusSeconds(3600))
                        .claim("role", "USER")
                        .build();
        return jwtEncoder
                .encode(
                        JwtEncoderParameters.from(
                                JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    /** 서명의 마지막 글자들을 바꿔 위조한 토큰. */
    private static String forge(String token) {
        return token.substring(0, token.length() - 4) + "AAAA";
    }
}
