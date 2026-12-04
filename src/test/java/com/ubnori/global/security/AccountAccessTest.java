package com.ubnori.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.auth.AuthErrorCode;
import com.ubnori.auth.mfa.MfaErrorCode;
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

    private static Authentication member(Role role, AccountStatus status, String... extra) {
        List<GrantedAuthority> authorities = new java.util.ArrayList<>();
        authorities.add(new SimpleGrantedAuthority(AccountAuthorities.role(role)));
        authorities.add(new SimpleGrantedAuthority(AccountAuthorities.status(status)));
        for (String authority : extra) {
            authorities.add(new SimpleGrantedAuthority(authority));
        }
        return UsernamePasswordAuthenticationToken.authenticated("1", "n/a", authorities);
    }

    /** 2단계 인증을 등록하고 이 로그인에서 코드까지 입력한 관리자. */
    private static Authentication verifiedAdmin() {
        return member(
                Role.ADMIN,
                AccountStatus.ACTIVE,
                AccountAuthorities.MFA_ENROLLED,
                AccountAuthorities.MFA_VERIFIED);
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
    void 로그인하지_않았으면_모든_규칙이_이유_없이_거부한다() {
        var anonymous =
                new AnonymousAuthenticationToken(
                        "key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));

        for (AccountAccess rule :
                List.of(
                        AccountAccess.active(),
                        AccountAccess.signedIn(),
                        AccountAccess.admin(),
                        AccountAccess.adminSetup())) {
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
    void 관리자_API는_2단계_인증까지_마친_ACTIVE_관리자만_쓸_수_있다() {
        assertGranted(check(AccountAccess.admin(), verifiedAdmin()));

        // 일반 회원은 인증을 마쳤어도 거부, 아직 인증 전인 관리자 계정도 거부
        assertDenied(
                check(AccountAccess.admin(), member(Role.USER, AccountStatus.ACTIVE)),
                CommonErrorCode.FORBIDDEN);
        assertDenied(
                check(
                        AccountAccess.admin(),
                        member(
                                Role.ADMIN,
                                AccountStatus.PENDING_VERIFICATION,
                                AccountAuthorities.MFA_ENROLLED,
                                AccountAuthorities.MFA_VERIFIED)),
                CommonErrorCode.FORBIDDEN);
        assertDenied(
                check(AccountAccess.admin(), member(Role.USER, AccountStatus.PENDING_VERIFICATION)),
                CommonErrorCode.FORBIDDEN);
    }

    @Test
    void 관리자라도_2단계_인증을_등록하지_않았으면_등록이_필요하다고_알린다() {
        assertDenied(
                check(AccountAccess.admin(), member(Role.ADMIN, AccountStatus.ACTIVE)),
                MfaErrorCode.MFA_SETUP_REQUIRED);
    }

    @Test
    void 등록은_했지만_이_로그인에서_코드를_입력하지_않았으면_코드_입력이_필요하다고_알린다() {
        assertDenied(
                check(
                        AccountAccess.admin(),
                        member(Role.ADMIN, AccountStatus.ACTIVE, AccountAuthorities.MFA_ENROLLED)),
                MfaErrorCode.MFA_REQUIRED);
    }

    @Test
    void 인증_표시만_있고_관리자가_아니면_열리지_않는다() {
        assertDenied(
                check(
                        AccountAccess.admin(),
                        member(
                                Role.USER,
                                AccountStatus.ACTIVE,
                                AccountAuthorities.MFA_ENROLLED,
                                AccountAuthorities.MFA_VERIFIED)),
                CommonErrorCode.FORBIDDEN);
    }

    @Test
    void 인증_등록_API는_코드를_입력하기_전의_관리자도_쓸_수_있지만_일반_회원은_못_쓴다() {
        assertGranted(check(AccountAccess.adminSetup(), member(Role.ADMIN, AccountStatus.ACTIVE)));
        assertGranted(check(AccountAccess.adminSetup(), verifiedAdmin()));

        assertDenied(
                check(AccountAccess.adminSetup(), member(Role.USER, AccountStatus.ACTIVE)),
                CommonErrorCode.FORBIDDEN);
        // 인증을 마치지 않은 관리자 계정은 등록도 못 한다.
        assertDenied(
                check(
                        AccountAccess.adminSetup(),
                        member(Role.ADMIN, AccountStatus.PENDING_VERIFICATION)),
                CommonErrorCode.FORBIDDEN);
    }

    @Test
    void 정지된_계정은_어떤_규칙에서든_ACCOUNT_SUSPENDED로_거부된다() {
        for (Role role : Role.values()) {
            for (AccountAccess rule :
                    List.of(
                            AccountAccess.active(),
                            AccountAccess.signedIn(),
                            AccountAccess.admin(),
                            AccountAccess.adminSetup())) {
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

    // 웹소켓 연결이 HTTP와 같은 ACTIVE 판정을 쓰도록 판정만 따로 뽑은 함수다.
    @Test
    void activeDenial은_ACTIVE_회원이면_일반이든_관리자든_비어_있다() {
        assertThat(AccountAccess.activeDenial(member(Role.USER, AccountStatus.ACTIVE))).isEmpty();
        assertThat(AccountAccess.activeDenial(member(Role.ADMIN, AccountStatus.ACTIVE))).isEmpty();
    }

    @Test
    void activeDenial은_인증을_마치지_않은_회원에게_VERIFICATION_REQUIRED를_준다() {
        for (AccountStatus status :
                List.of(
                        AccountStatus.PENDING_VERIFICATION,
                        AccountStatus.UNDER_REVIEW,
                        AccountStatus.REJECTED)) {
            assertThat(AccountAccess.activeDenial(member(Role.USER, status)))
                    .contains(AuthErrorCode.VERIFICATION_REQUIRED);
        }
    }

    @Test
    void activeDenial은_정지된_계정에게_ACCOUNT_SUSPENDED를_준다() {
        assertThat(AccountAccess.activeDenial(member(Role.USER, AccountStatus.SUSPENDED)))
                .contains(AuthErrorCode.ACCOUNT_SUSPENDED);
        // 정지가 어떤 다른 권한보다 먼저다.
        assertThat(
                        AccountAccess.activeDenial(
                                member(
                                        Role.USER,
                                        AccountStatus.ACTIVE,
                                        AccountAuthorities.status(AccountStatus.SUSPENDED))))
                .contains(AuthErrorCode.ACCOUNT_SUSPENDED);
    }

    @Test
    void activeDenial은_로그인하지_않았으면_UNAUTHORIZED를_준다() {
        var anonymous =
                new AnonymousAuthenticationToken(
                        "key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));

        assertThat(AccountAccess.activeDenial(null)).contains(CommonErrorCode.UNAUTHORIZED);
        assertThat(AccountAccess.activeDenial(anonymous)).contains(CommonErrorCode.UNAUTHORIZED);
    }

    @Test
    void 계정_상태만으로_판정해도_Authentication_판정과_모든_상태에서_같다() {
        for (AccountStatus status : AccountStatus.values()) {
            assertThat(AccountAccess.activeDenialFor(status))
                    .as("상태 %s", status)
                    .isEqualTo(AccountAccess.activeDenial(member(Role.USER, status)));
        }
        assertThat(AccountAccess.activeDenialFor(AccountStatus.ACTIVE)).isEmpty();
        assertThat(AccountAccess.activeDenialFor(AccountStatus.SUSPENDED))
                .contains(AuthErrorCode.ACCOUNT_SUSPENDED);
    }
}
