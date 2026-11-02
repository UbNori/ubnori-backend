package com.ubnori.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.auth.AuthErrorCode;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.exception.ErrorCode;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** 상태·역할 조합마다 어떤 규칙을 통과하고, 거부되면 어떤 이유 코드가 담기는지 표로 확인한다. */
class AccountAccessTest {

    private static Authentication member(Role role, AccountStatus status) {
        List<GrantedAuthority> authorities =
                List.of(
                        new SimpleGrantedAuthority(AccountAuthorities.role(role)),
                        new SimpleGrantedAuthority(AccountAuthorities.status(status)));
        return UsernamePasswordAuthenticationToken.authenticated("1", "n/a", authorities);
    }

    private static AuthorizationResult check(AccountAccess rule, Authentication authentication) {
        return rule.authorize(() -> authentication, null);
    }

    private static void assertGranted(AuthorizationResult result) {
        assertThat(result.isGranted()).isTrue();
    }

    private static void assertDenied(AuthorizationResult result, ErrorCode expected) {
        assertThat(result.isGranted()).isFalse();
        assertThat(result).isInstanceOf(DeniedDecision.class);
        assertThat(((DeniedDecision) result).errorCode()).isEqualTo(expected);
    }

    @Test
    void 로그인하지_않았으면_세_규칙_모두_이유_없이_거부한다() {
        var anonymous =
                new AnonymousAuthenticationToken(
                        "key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));

        for (AccountAccess rule :
                List.of(AccountAccess.active(), AccountAccess.signedIn(), AccountAccess.admin())) {
            AuthorizationResult result = check(rule, anonymous);
            assertThat(result.isGranted()).isFalse();
            // 이유가 없어야 진입점이 401(로그인 필요)로 응답한다.
            assertThat(result).isNotInstanceOf(DeniedDecision.class);
        }
        assertThat(check(AccountAccess.active(), null).isGranted()).isFalse();
    }

    @Test
    void 인증을_마치지_않은_회원은_인증_후_기능에서_VERIFICATION_REQUIRED로_거부된다() {
        for (AccountStatus status :
                List.of(
                        AccountStatus.PENDING_VERIFICATION,
                        AccountStatus.UNDER_REVIEW,
                        AccountStatus.REJECTED)) {
            assertDenied(
                    check(AccountAccess.active(), member(Role.USER, status)),
                    AuthErrorCode.VERIFICATION_REQUIRED);
        }
    }

    @Test
    void 인증을_마친_회원은_인증_후_기능을_쓸_수_있다() {
        assertGranted(check(AccountAccess.active(), member(Role.USER, AccountStatus.ACTIVE)));
        assertGranted(check(AccountAccess.active(), member(Role.ADMIN, AccountStatus.ACTIVE)));
    }

    @Test
    void 온보딩_API는_정지되지_않은_모든_로그인_회원이_쓸_수_있다() {
        for (AccountStatus status : AccountStatus.values()) {
            if (status == AccountStatus.SUSPENDED) {
                continue;
            }
            assertGranted(check(AccountAccess.signedIn(), member(Role.USER, status)));
        }
    }

    @Test
    void 관리자_API는_ACTIVE_상태의_관리자만_쓸_수_있다() {
        assertGranted(check(AccountAccess.admin(), member(Role.ADMIN, AccountStatus.ACTIVE)));

        // 일반 회원은 인증을 마쳤어도 거부, 아직 인증 전인 관리자 계정도 거부
        assertDenied(
                check(AccountAccess.admin(), member(Role.USER, AccountStatus.ACTIVE)),
                CommonErrorCode.FORBIDDEN);
        assertDenied(
                check(
                        AccountAccess.admin(),
                        member(Role.ADMIN, AccountStatus.PENDING_VERIFICATION)),
                CommonErrorCode.FORBIDDEN);
        assertDenied(
                check(AccountAccess.admin(), member(Role.USER, AccountStatus.PENDING_VERIFICATION)),
                CommonErrorCode.FORBIDDEN);
    }

    @Test
    void 정지된_계정은_어떤_규칙에서든_ACCOUNT_SUSPENDED로_거부된다() {
        for (Role role : Role.values()) {
            for (AccountAccess rule :
                    List.of(
                            AccountAccess.active(),
                            AccountAccess.signedIn(),
                            AccountAccess.admin())) {
                assertDenied(
                        check(rule, member(role, AccountStatus.SUSPENDED)),
                        AuthErrorCode.ACCOUNT_SUSPENDED);
            }
        }
    }

    @Test
    void 상태_권한이_없는_로그인_정보는_인증_후_기능에서_거부된다() {
        Authentication noStatus =
                UsernamePasswordAuthenticationToken.authenticated(
                        "1", "n/a", List.of(new SimpleGrantedAuthority("ROLE_USER")));

        assertDenied(check(AccountAccess.active(), noStatus), AuthErrorCode.VERIFICATION_REQUIRED);
    }
}
