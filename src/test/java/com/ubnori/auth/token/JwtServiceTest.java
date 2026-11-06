package com.ubnori.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.user.Role;
import com.ubnori.user.User;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.util.ReflectionTestUtils;

class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-key-0123456789-abcdefghij";

    private final JwtConfig config = new JwtConfig();
    private final JwtProperties properties = properties(SECRET, "ubnori");
    private final JwtDecoder decoder = config.jwtDecoder(properties);

    private static JwtProperties properties(String secret, String issuer) {
        return new JwtProperties(issuer, Duration.ofMinutes(30), Duration.ofDays(14), secret, true);
    }

    private JwtService service(JwtProperties props, Clock clock) {
        return new JwtService(config.jwtEncoder(props), props, clock);
    }

    private static User user(long id, Role role) {
        User user = User.builder().email("a@example.com").nickname("닉네임").role(role).build();
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    @Test
    void 발급한_토큰에는_회원ID_역할_발급자_만료시각이_들어_있다() {
        var token = service(properties, Clock.systemUTC()).issueAccessToken(user(7L, Role.USER));

        Jwt jwt = decoder.decode(token.value());

        assertThat(jwt.getSubject()).isEqualTo("7");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("USER");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("ubnori");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()))
                .isEqualTo(Duration.ofMinutes(30));
        assertThat(token.expiresInSeconds()).isEqualTo(1800);
    }

    @Test
    void 인증을_마친_토큰에만_mfa_표시가_들어간다() {
        var service = service(properties, Clock.systemUTC());

        var withMfa = decoder.decode(service.issueAccessToken(user(1L, Role.ADMIN), true).value());
        var plain = decoder.decode(service.issueAccessToken(user(1L, Role.ADMIN), false).value());
        var defaultToken = decoder.decode(service.issueAccessToken(user(1L, Role.ADMIN)).value());

        assertThat(withMfa.getClaimAsBoolean("mfa")).isTrue();
        assertThat(plain.getClaims()).doesNotContainKey("mfa");
        assertThat(defaultToken.getClaims()).doesNotContainKey("mfa");
    }

    @Test
    void 관리자_토큰의_역할은_ADMIN이다() {
        var token = service(properties, Clock.systemUTC()).issueAccessToken(user(1L, Role.ADMIN));

        assertThat(decoder.decode(token.value()).getClaimAsString("role")).isEqualTo("ADMIN");
    }

    @Test
    void 토큰에는_이메일_닉네임_계정상태_같은_정보를_담지_않는다() {
        var token = service(properties, Clock.systemUTC()).issueAccessToken(user(7L, Role.USER));

        assertThat(decoder.decode(token.value()).getClaims().keySet())
                .isSubsetOf(Set.of("iss", "sub", "iat", "exp", "role"));
    }

    @Test
    void 다른_키로_서명한_토큰은_거부한다() {
        var forged =
                service(
                                properties("another-secret-key-0123456789-abcdefghijk", "ubnori"),
                                Clock.systemUTC())
                        .issueAccessToken(user(7L, Role.USER));

        assertThatThrownBy(() -> decoder.decode(forged.value())).isInstanceOf(JwtException.class);
    }

    @Test
    void 내용을_바꾼_토큰은_거부한다() {
        String token =
                service(properties, Clock.systemUTC())
                        .issueAccessToken(user(7L, Role.USER))
                        .value();
        String[] parts = token.split("\\.");
        String payload =
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String tampered =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                payload.replace("\"USER\"", "\"ADMIN\"")
                                        .getBytes(StandardCharsets.UTF_8));

        assertThat(payload).contains("\"USER\"");
        assertThatThrownBy(() -> decoder.decode(parts[0] + "." + tampered + "." + parts[2]))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void 만료된_토큰은_거부한다() {
        Clock anHourAgo =
                Clock.fixed(Instant.now().minus(Duration.ofHours(1)), java.time.ZoneOffset.UTC);
        var expired = service(properties, anHourAgo).issueAccessToken(user(7L, Role.USER));

        assertThatThrownBy(() -> decoder.decode(expired.value()))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void 발급자가_다른_토큰은_거부한다() {
        var other =
                service(properties(SECRET, "someone-else"), Clock.systemUTC())
                        .issueAccessToken(user(7L, Role.USER));

        assertThatThrownBy(() -> decoder.decode(other.value())).isInstanceOf(JwtException.class);
    }

    @Test
    void 서명_키가_짧거나_없으면_설정_단계에서_실패한다() {
        assertThatThrownBy(() -> properties("too-short", "ubnori"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JWT_SECRET");
        assertThatThrownBy(() -> properties(null, "ubnori"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties("", "ubnori"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
