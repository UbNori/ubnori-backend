package com.ubnori.realtime;

import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.security.AccountAccess;
import com.ubnori.user.AccountAuthInfo;
import com.ubnori.user.UserRepository;
import org.springframework.stereotype.Component;

/**
 * 게임 요청을 처리하기 전에 계정 상태를 DB에서 다시 확인한다. 연결의 사용자(Principal)가 가진 권한은 CONNECT 때의 값이라, 그 뒤에 정지되거나 바뀐 회원이
 * 계속 두는 것을 막으려면 요청마다 다시 읽어야 한다. 판정은 HTTP·CONNECT와 같다({@link AccountAccess}).
 *
 * <p>요청당 기본키 조회 한 번이다(던지기·이동은 사람 속도의 행동이라 부담이 작다).
 */
@Component
class PlayerAccountCheck {

    private final UserRepository users;

    PlayerAccountCheck(UserRepository users) {
        this.users = users;
    }

    /** ACTIVE 회원이 아니면 이유 코드를 담은 {@link BusinessException}을 던진다. */
    void requireActive(long userId) {
        AccountAuthInfo info =
                users.findAuthInfoById(userId)
                        .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
        AccountAccess.activeDenialFor(info.getAccountStatus())
                .ifPresent(
                        code -> {
                            throw new BusinessException(code);
                        });
    }
}
