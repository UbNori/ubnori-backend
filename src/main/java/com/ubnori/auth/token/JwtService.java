package com.ubnori.auth.token;

import com.ubnori.user.User;
import java.time.Clock;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/** Access 토큰을 발급한다. 토큰에는 회원 ID(sub)와 역할(role)만 담는다. 계정 상태(승인 여부 등)는 바뀔 수 있어 토큰에 넣지 않는다. */
@Component
public class JwtService {

    public static final String ROLE_CLAIM = "role";
    public static final String MFA_CLAIM = "mfa";

    private final JwtEncoder encoder;
    private final JwtProperties properties;
    private final Clock clock;

    public JwtService(JwtEncoder encoder, JwtProperties properties, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
    }

    public AccessToken issueAccessToken(User user) {
        return issueAccessToken(user, false);
    }

    /**
     * @param mfa 이 로그인이 2단계 인증(TOTP)을 마쳤는지. true면 {@code mfa} 클레임을 담는다. 관리자 API는 이 표시가 있어야 열린다(권한
     *     판단은 DB의 등록 여부와 함께 한다).
     */
    public AccessToken issueAccessToken(User user, boolean mfa) {
        Instant now = clock.instant();
        JwtClaimsSet.Builder builder =
                JwtClaimsSet.builder()
                        .issuer(properties.issuer())
                        .subject(String.valueOf(user.getId()))
                        .issuedAt(now)
                        .expiresAt(now.plus(properties.accessTokenTtl()))
                        .claim(ROLE_CLAIM, user.getRole().name());
        if (mfa) {
            builder.claim(MFA_CLAIM, true);
        }
        JwtClaimsSet claims = builder.build();
        String value =
                encoder.encode(
                                JwtEncoderParameters.from(
                                        JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                        .getTokenValue();
        return new AccessToken(value, properties.accessTokenTtl().toSeconds());
    }

    public record AccessToken(String value, long expiresInSeconds) {}
}
