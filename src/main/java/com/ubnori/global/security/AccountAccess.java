package com.ubnori.global.security;

import com.ubnori.auth.AuthErrorCode;
import com.ubnori.auth.mfa.MfaErrorCode;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.exception.ErrorCode;
import com.ubnori.user.AccountStatus;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * 경로별 접근 규칙. 로그인하지 않은 요청은 거부만 하고(401은 진입점이 응답한다), 정지된 계정은 어떤 규칙에서든 먼저 막는다. 거부할 때는 이유를 에러 코드로 담아
 * 프런트가 화면을 고를 수 있게 한다.
 *
 * <table>
 *   <tr><th>규칙</th><th>허용</th><th>거부 코드</th></tr>
 *   <tr><td>{@link #active()}</td><td>학적 인증을 마친(ACTIVE) 회원</td><td>VERIFICATION_REQUIRED</td></tr>
 *   <tr><td>{@link #signedIn()}</td><td>정지되지 않은 모든 로그인 회원 (온보딩용)</td><td>-</td></tr>
 *   <tr><td>{@link #admin()}</td><td>ACTIVE 상태의 관리자 + <b>2단계 인증을 마친 로그인</b></td><td>FORBIDDEN, MFA_SETUP_REQUIRED(2단계 인증 미등록), MFA_REQUIRED(이 로그인에서 코드 미입력)</td></tr>
 *   <tr><td>{@link #adminSetup()}</td><td>ACTIVE 상태의 관리자(2단계 인증 전). 2단계 인증을 등록·확인하는 API용</td><td>FORBIDDEN</td></tr>
 * </table>
 */
public final class AccountAccess implements AuthorizationManager<RequestAuthorizationContext> {

    private enum Level {
        ACTIVE,
        SIGNED_IN,
        ADMIN,
        ADMIN_SETUP
    }

    private final Level level;

    private AccountAccess(Level level) {
        this.level = level;
    }

    public static AccountAccess active() {
        return new AccountAccess(Level.ACTIVE);
    }

    public static AccountAccess signedIn() {
        return new AccountAccess(Level.SIGNED_IN);
    }

    /** 2단계 인증까지 마친 ACTIVE 관리자. */
    public static AccountAccess admin() {
        return new AccountAccess(Level.ADMIN);
    }

    /** 2단계 인증을 마치기 전의 ACTIVE 관리자. 2단계 인증을 등록·확인하는 API에만 쓴다(그 API로 마치는 것이므로). */
    public static AccountAccess adminSetup() {
        return new AccountAccess(Level.ADMIN_SETUP);
    }

    /**
     * ACTIVE 회원만 쓸 수 있는 기능({@link #active()})이 이 로그인 정보를 거부하는 이유. 비어 있으면 통과다. HTTP 규칙과 웹소켓 연결이 같은
     * 판정을 쓰도록 따로 뽑았다: 로그인하지 않았으면 UNAUTHORIZED, 정지된 계정은 ACCOUNT_SUSPENDED(다른 어떤 권한보다 먼저), 학적 인증을 마치지
     * 않았으면 VERIFICATION_REQUIRED.
     */
    public static Optional<ErrorCode> activeDenial(Authentication auth) {
        if (isNotLoggedIn(auth)) {
            return Optional.of(CommonErrorCode.UNAUTHORIZED);
        }
        return activeDenial(AuthorityUtils.authorityListToSet(auth.getAuthorities()));
    }

    /**
     * 계정 상태만 아는 곳(연결된 뒤 요청마다 DB에서 상태를 다시 읽는 실시간 처리기)이 쓰는 같은 판정. {@link
     * #activeDenial(Authentication)}과 결과가 같다.
     */
    public static Optional<ErrorCode> activeDenialFor(AccountStatus status) {
        return activeDenial(Set.of(AccountAuthorities.status(status)));
    }

    private static Optional<ErrorCode> activeDenial(Set<String> authorities) {
        if (authorities.contains(AccountAuthorities.SUSPENDED)) {
            return Optional.of(AuthErrorCode.ACCOUNT_SUSPENDED);
        }
        return authorities.contains(AccountAuthorities.ACTIVE)
                ? Optional.empty()
                : Optional.of(AuthErrorCode.VERIFICATION_REQUIRED);
    }

    private static boolean isNotLoggedIn(Authentication auth) {
        return auth == null
                || auth instanceof AnonymousAuthenticationToken
                || !auth.isAuthenticated();
    }

    @Override
    public AuthorizationResult authorize(
            Supplier<? extends Authentication> authentication,
            RequestAuthorizationContext context) {
        Authentication auth = authentication.get();
        if (isNotLoggedIn(auth)) {
            return new AuthorizationDecision(false);
        }
        Set<String> authorities = AuthorityUtils.authorityListToSet(auth.getAuthorities());
        if (authorities.contains(AccountAuthorities.SUSPENDED)) {
            return new DeniedDecision(AuthErrorCode.ACCOUNT_SUSPENDED);
        }
        boolean active = authorities.contains(AccountAuthorities.ACTIVE);
        return switch (level) {
            case SIGNED_IN -> new AuthorizationDecision(true);
            case ACTIVE ->
                    activeDenial(authorities)
                            .<AuthorizationResult>map(DeniedDecision::new)
                            .orElseGet(() -> new AuthorizationDecision(true));
            case ADMIN_SETUP ->
                    active && authorities.contains(AccountAuthorities.ADMIN)
                            ? new AuthorizationDecision(true)
                            : new DeniedDecision(CommonErrorCode.FORBIDDEN);
            case ADMIN -> {
                if (!active || !authorities.contains(AccountAuthorities.ADMIN)) {
                    yield new DeniedDecision(CommonErrorCode.FORBIDDEN);
                }
                if (authorities.contains(AccountAuthorities.MFA_VERIFIED)) {
                    yield new AuthorizationDecision(true);
                }
                // 이유를 나눠 알려 프런트가 등록 화면과 코드 입력 화면 중 알맞은 곳으로 안내하게 한다.
                yield new DeniedDecision(
                        authorities.contains(AccountAuthorities.MFA_ENROLLED)
                                ? MfaErrorCode.MFA_REQUIRED
                                : MfaErrorCode.MFA_SETUP_REQUIRED);
            }
        };
    }
}
