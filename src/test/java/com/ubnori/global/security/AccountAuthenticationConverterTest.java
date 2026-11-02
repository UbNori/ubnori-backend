package com.ubnori.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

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

    record Info(Role getRole, AccountStatus getAccountStatus) implements AccountAuthInfo {}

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
                new AccountAuthenticationConverter(userRepository).convert(jwt("7", "ADMIN"));

        assertThat(authentication.getName()).isEqualTo("7");
        assertThat(authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .containsExactlyInAnyOrder("ROLE_USER", "STATUS_PENDING_VERIFICATION");
    }

    @Test
    void 정지된_회원의_상태도_권한으로_담긴다() {
        when(userRepository.findAuthInfoById(7L))
                .thenReturn(Optional.of(new Info(Role.ADMIN, AccountStatus.SUSPENDED)));

        var authentication =
                new AccountAuthenticationConverter(userRepository).convert(jwt("7", "ADMIN"));

        assertThat(authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "STATUS_SUSPENDED");
    }

    @Test
    void 없는_회원의_토큰은_거부한다() {
        when(userRepository.findAuthInfoById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                new AccountAuthenticationConverter(userRepository)
                                        .convert(jwt("7", "USER")))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void 회원_번호가_숫자가_아니면_거부한다() {
        assertThatThrownBy(
                        () ->
                                new AccountAuthenticationConverter(userRepository)
                                        .convert(jwt("abc", "USER")))
                .isInstanceOf(InvalidBearerTokenException.class);
    }
}
