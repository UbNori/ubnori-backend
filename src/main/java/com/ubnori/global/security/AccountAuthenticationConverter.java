package com.ubnori.global.security;

import com.ubnori.user.AccountAuthInfo;
import com.ubnori.user.UserRepository;
import java.util.List;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * 검증을 통과한 Access 토큰으로 로그인 정보를 만든다. 역할과 계정 상태는 토큰이 아니라 **요청마다 DB에서 읽는다.** 토큰은 최대 30분간 유효해서, 토큰의 값을
 * 믿으면 승인·정지·권한 변경이 그만큼 늦게 반영되기 때문이다. 토큰의 role 클레임은 화면 표시용 참고값일 뿐 권한 판단에 쓰지 않는다.
 *
 * <p>요청당 기본키 조회 한 번이 든다. 부하가 문제가 되면 이 자리에 짧은 캐시를 둔다.
 */
public class AccountAuthenticationConverter
        implements Converter<Jwt, AbstractOAuth2TokenAuthenticationToken<Jwt>> {

    private final UserRepository userRepository;

    public AccountAuthenticationConverter(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public AbstractOAuth2TokenAuthenticationToken<Jwt> convert(Jwt jwt) {
        AccountAuthInfo info =
                userRepository
                        .findAuthInfoById(userId(jwt))
                        .orElseThrow(() -> invalidToken("존재하지 않는 회원입니다."));
        List<GrantedAuthority> authorities =
                List.of(
                        new SimpleGrantedAuthority(AccountAuthorities.role(info.getRole())),
                        new SimpleGrantedAuthority(
                                AccountAuthorities.status(info.getAccountStatus())));
        return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
    }

    private static Long userId(Jwt jwt) {
        try {
            return Long.valueOf(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw invalidToken("회원 번호가 올바르지 않습니다.");
        }
    }

    private static InvalidBearerTokenException invalidToken(String description) {
        return new InvalidBearerTokenException(description);
    }
}
