package com.ubnori.global.security;

import com.ubnori.auth.AuthErrorCode;
import com.ubnori.global.exception.CommonErrorCode;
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
 *   <tr><td>{@link #admin()}</td><td>ACTIVE 상태의 관리자</td><td>FORBIDDEN</td></tr>
 * </table>
 */
public final class AccountAccess implements AuthorizationManager<RequestAuthorizationContext> {

    private enum Level {
        ACTIVE,
        SIGNED_IN,
        ADMIN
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

    public static AccountAccess admin() {
        return new AccountAccess(Level.ADMIN);
    }

    @Override
    public AuthorizationResult authorize(
            Supplier<? extends Authentication> authentication,
            RequestAuthorizationContext context) {
        Authentication auth = authentication.get();
        if (auth == null
                || auth instanceof AnonymousAuthenticationToken
                || !auth.isAuthenticated()) {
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
                    active
                            ? new AuthorizationDecision(true)
                            : new DeniedDecision(AuthErrorCode.VERIFICATION_REQUIRED);
            case ADMIN ->
                    active && authorities.contains(AccountAuthorities.ADMIN)
                            ? new AuthorizationDecision(true)
                            : new DeniedDecision(CommonErrorCode.FORBIDDEN);
        };
    }
}
