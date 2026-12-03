package com.ubnori.realtime;

import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.exception.ErrorCode;
import com.ubnori.global.security.AccountAccess;
import com.ubnori.global.security.AccountAuthenticationConverter;
import java.security.Principal;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * 클라이언트가 보낸 STOMP 프레임이 들어오는 문 앞의 확인기. 모든 프레임이 여기를 지난다.
 *
 * <ul>
 *   <li>CONNECT(STOMP): {@code Authorization: Bearer} 토큰을 HTTP API와 같은 방식으로 확인하고(서명·만료·발급자, 회원 상태는
 *       DB), ACTIVE 회원만 통과시킨다. 통과하면 이 연결의 사용자(Principal)는 토큰의 회원 번호다.
 *   <li>DISCONNECT, UNSUBSCRIBE, 하트비트: 인증 여부와 상관없이 통과한다.
 *   <li>그 밖의 프레임(SUBSCRIBE, SEND 등): 인증된 연결만, 그리고 허용 목록에 있는 것만 통과한다. 어긋나면 거절한다.
 * </ul>
 *
 * 거절은 {@link StompRejectedException}으로 알리고, 오류 처리기가 코드를 담은 ERROR 프레임을 만든다. 토큰 값은 예외 메시지·로그 어디에도 넣지
 * 않는다.
 */
@Component
class StompAuthInterceptor implements ChannelInterceptor {

    private static final String BEARER = "Bearer ";

    private final JwtDecoder jwtDecoder;
    private final AccountAuthenticationConverter converter;
    private final ConnectTimeoutGuard guard;
    private final StompDestinationRules rules;

    StompAuthInterceptor(
            JwtDecoder jwtDecoder,
            AccountAuthenticationConverter converter,
            ConnectTimeoutGuard guard,
            StompDestinationRules rules) {
        this.jwtDecoder = jwtDecoder;
        this.converter = converter;
        this.guard = guard;
        this.rules = rules;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor =
                MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            accessor = StompHeaderAccessor.wrap(message);
        }
        StompCommand command = accessor.getCommand();
        if (command == null) {
            return message; // 하트비트
        }
        switch (command) {
            case CONNECT, STOMP -> authenticate(accessor);
            case DISCONNECT, UNSUBSCRIBE -> {}
            default -> authorize(accessor, command);
        }
        return message;
    }

    /** 인증된 연결의 SUBSCRIBE·SEND를 허용 목록으로 확인한다. 그 밖의 명령(ACK, 트랜잭션 등)은 쓰지 않으므로 거절한다. */
    private void authorize(StompHeaderAccessor accessor, StompCommand command) {
        Principal user = accessor.getUser();
        if (user == null) {
            throw new StompRejectedException(CommonErrorCode.UNAUTHORIZED);
        }
        switch (command) {
            case SUBSCRIBE -> rules.checkSubscribe(accessor.getDestination(), userId(user));
            case SEND -> rules.checkSend(accessor.getDestination());
            default -> throw new StompRejectedException(CommonErrorCode.FORBIDDEN);
        }
    }

    /** 연결의 사용자 이름은 토큰의 회원 번호다. 숫자가 아니면 우리가 만든 사용자가 아니므로 거절한다. */
    private static long userId(Principal user) {
        try {
            return Long.parseLong(user.getName());
        } catch (NumberFormatException e) {
            throw new StompRejectedException(CommonErrorCode.FORBIDDEN);
        }
    }

    private void authenticate(StompHeaderAccessor accessor) {
        if (accessor.getUser() != null) {
            // 이미 인증된 연결이 사용자를 바꾸려는 시도(스프링도 두 번째 CONNECT를 먼저 거절하지만, 여기서도 막는다).
            throw new StompRejectedException(CommonErrorCode.FORBIDDEN);
        }
        Authentication authentication =
                verify(accessor.getFirstNativeHeader(HttpHeaders.AUTHORIZATION));
        Optional<ErrorCode> denial = AccountAccess.activeDenial(authentication);
        if (denial.isPresent()) {
            throw new StompRejectedException(denial.get());
        }
        accessor.setUser(authentication);
        guard.markAuthenticated(accessor.getSessionId());
    }

    /** 토큰을 확인해 로그인 정보를 만든다. 이유가 무엇이든 실패는 UNAUTHORIZED이고, 원인(토큰 조각이 담길 수 있다)은 남기지 않는다. */
    private Authentication verify(String authorization) {
        if (authorization == null
                || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            throw new StompRejectedException(CommonErrorCode.UNAUTHORIZED);
        }
        String token = authorization.substring(BEARER.length()).trim();
        if (token.isEmpty()) {
            throw new StompRejectedException(CommonErrorCode.UNAUTHORIZED);
        }
        try {
            Jwt jwt = jwtDecoder.decode(token);
            Authentication authentication = converter.convert(jwt);
            if (authentication == null) {
                throw new StompRejectedException(CommonErrorCode.UNAUTHORIZED);
            }
            return authentication;
        } catch (JwtException | AuthenticationException e) {
            throw new StompRejectedException(CommonErrorCode.UNAUTHORIZED);
        }
    }
}
