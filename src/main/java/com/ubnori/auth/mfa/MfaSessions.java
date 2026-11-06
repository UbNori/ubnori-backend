package com.ubnori.auth.mfa;

import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 2단계 인증을 마친 로그인이 아직 유효한지 판단한다. 코드를 입력한 시각에서 {@code sessionTtl}이 지나면 다시 입력해야 한다(재발급으로 늘어나지 않는다).
 */
@Component
@RequiredArgsConstructor
public class MfaSessions {

    private final Clock clock;
    private final MfaProperties properties;

    public Instant now() {
        return clock.instant();
    }

    public boolean isActive(Instant verifiedAt) {
        return verifiedAt != null
                && clock.instant().isBefore(verifiedAt.plus(properties.sessionTtl()));
    }
}
