package com.ubnori.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ubnori.auth.mfa.AdminTotpRepository;
import com.ubnori.user.AccountAuthInfo;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.user.UserRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

@ExtendWith(MockitoExtension.class)
class AccountAuthenticationConverterTest {

    @Mock UserRepository userRepository;
    @Mock AdminTotpRepository totpRepository;

    record Info(Role getRole, AccountStatus getAccountStatus) implements AccountAuthInfo {}

    private static Jwt jwtWithMfa(String subject, boolean mfa) {
        return Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject(subject)
                .claim("role", "ADMIN")
                .claim("mfa", mfa)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(1800))
                .build();
    }

    private static Jwt jwt(String subject, String roleClaim) {
        return Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject(subject)
                .claim("role", roleClaim)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(1800))
                .build();
    }

    @Test
    void 권한은_토큰의_role이_아니라_DB의_역할과_상태로_만든다() {
        // 토큰은 ADMIN이라고 하지만 DB에서는 일반 회원이고 아직 인증 전이다.
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.USER, AccountStatus.PENDING_VERIFICATION)));

        var authentication =
                new AccountAuthenticationConverter(userRepository, totpRepository)
                        .convert(jwt("7", "ADMIN"));

        assertThat(authentication.getName()).isEqualTo("7");
        assertThat(authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .containsExactlyInAnyOrder("ROLE_USER", "STATUS_PENDING_VERIFICATION");
    }

    @Test
    void 정지된_회원의_상태도_권한으로_담긴다() {
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.ADMIN, AccountStatus.SUSPENDED)));

        var authentication =
                new AccountAuthenticationConverter(userRepository, totpRepository)
                        .convert(jwt("7", "ADMIN"));

        assertThat(authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "STATUS_SUSPENDED");
    }

    @Test
    void 없는_회원의_토큰은_거부한다() {
        when(userRepository.findAuthInfoById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                new AccountAuthenticationConverter(userRepository, totpRepository)
                                        .convert(jwt("7", "USER")))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void 탈퇴한_회원의_토큰은_없는_회원처럼_거부한다() {
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.USER, AccountStatus.WITHDRAWN)));

        assertThatThrownBy(
                        () ->
                                new AccountAuthenticationConverter(userRepository, totpRepository)
                                        .convert(jwt("7", "USER")))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void 회원_번호가_숫자가_아니면_거부한다() {
        assertThatThrownBy(
                        () ->
                                new AccountAuthenticationConverter(userRepository, totpRepository)
                                        .convert(jwt("abc", "USER")))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    // ---- 관리자 2단계 인증 ----

    private java.util.List<String> authoritiesOf(Jwt jwt) {
        return new AccountAuthenticationConverter(userRepository, totpRepository)
                .convert(jwt).getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .toList();
    }

    @Test
    void 등록을_마친_관리자가_코드를_입력한_로그인이면_둘_다_담긴다() {
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.ADMIN, AccountStatus.ACTIVE)));
        when(totpRepository.existsByUserIdAndEnabledAtIsNotNull(7L)).thenReturn(true);

        assertThat(authoritiesOf(jwtWithMfa("7", true)))
                .containsExactlyInAnyOrder(
                        "ROLE_ADMIN", "STATUS_ACTIVE", "MFA_ENROLLED", "MFA_VERIFIED");
    }

    @Test
    void 등록은_했지만_이_로그인에서_코드를_입력하지_않았으면_등록_표시만_담긴다() {
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.ADMIN, AccountStatus.ACTIVE)));
        when(totpRepository.existsByUserIdAndEnabledAtIsNotNull(7L)).thenReturn(true);

        assertThat(authoritiesOf(jwtWithMfa("7", false)))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "STATUS_ACTIVE", "MFA_ENROLLED");
    }

    @Test
    void 토큰에_표시가_있어도_DB에_등록이_없으면_인정하지_않는다_운영자가_초기화한_경우() {
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.ADMIN, AccountStatus.ACTIVE)));
        when(totpRepository.existsByUserIdAndEnabledAtIsNotNull(7L)).thenReturn(false);

        assertThat(authoritiesOf(jwtWithMfa("7", true)))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "STATUS_ACTIVE");
    }

    @Test
    void 관리자가_아니면_등록_여부를_조회하지도_않고_표시도_인정하지_않는다() {
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.USER, AccountStatus.ACTIVE)));

        assertThat(authoritiesOf(jwtWithMfa("7", true)))
                .containsExactlyInAnyOrder("ROLE_USER", "STATUS_ACTIVE");
        verify(totpRepository, never()).existsByUserIdAndEnabledAtIsNotNull(7L);
    }
}
