package com.ubnori.auth;

import com.ubnori.auth.dto.AuthResponse;
import com.ubnori.auth.dto.AuthResult;
import com.ubnori.auth.dto.LoginRequest;
import com.ubnori.auth.dto.SignupRequest;
import com.ubnori.auth.dto.SignupResponse;
import com.ubnori.auth.mfa.MfaSessions;
import com.ubnori.auth.token.JwtService;
import com.ubnori.auth.token.RefreshTokenStore;
import com.ubnori.auth.token.RefreshTokenStore.RefreshSession;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class AuthService {

    /** BCrypt는 72바이트까지만 읽는다. 그보다 긴 입력은 비교하지 않고 실패로 처리한다. */
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenStore refreshTokenStore;
    private final MfaSessions mfaSessions;

    /** 없는 이메일로 로그인할 때도 해시 비교를 한 번 하게 해, 응답 시간으로 가입 여부를 알아내지 못하게 한다. */
    private final String dummyHash;

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RefreshTokenStore refreshTokenStore,
            MfaSessions mfaSessions) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenStore = refreshTokenStore;
        this.mfaSessions = mfaSessions;
        this.dummyHash = passwordEncoder.encode("ubnori-dummy-password");
    }

    /**
     * 이 메서드 전체에는 트랜잭션을 걸지 않는다. 동시에 같은 이메일로 가입해 저장이 실패해도, 이어서 중복 여부를 다시 조회해 알맞은 오류를 돌려줘야 하기 때문이다.
     */
    public SignupResponse signup(SignupRequest request) {
        String email = normalizeEmail(request.email());
        String nickname = request.nickname().strip();

        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
        }
        if (userRepository.existsByNickname(nickname)) {
            throw new BusinessException(AuthErrorCode.NICKNAME_ALREADY_EXISTS);
        }

        User user =
                User.builder()
                        .email(email)
                        .passwordHash(passwordEncoder.encode(request.password()))
                        .nickname(nickname)
                        .build();
        try {
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // 위 확인과 저장 사이에 같은 값으로 가입한 요청이 끼어든 경우
            if (userRepository.existsByEmail(email)) {
                throw new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
            }
            if (userRepository.existsByNickname(nickname)) {
                throw new BusinessException(AuthErrorCode.NICKNAME_ALREADY_EXISTS);
            }
            throw e;
        }
        log.info("회원가입 userId={}", user.getId());
        return SignupResponse.from(user);
    }

    public AuthResult login(LoginRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new BusinessException(AuthErrorCode.INVALID_CREDENTIALS);
        }

        Optional<User> found = userRepository.findByEmail(normalizeEmail(request.email()));
        // 소셜 로그인 전용 계정은 비밀번호가 없다.
        String hash = found.map(User::getPasswordHash).filter(h -> !h.isBlank()).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(request.password(), hash);

        if (found.isEmpty() || !matches) {
            throw new BusinessException(AuthErrorCode.INVALID_CREDENTIALS);
        }
        User user = found.get();
        if (user.getAccountStatus() == AccountStatus.SUSPENDED) {
            throw new BusinessException(AuthErrorCode.ACCOUNT_SUSPENDED);
        }
        log.info("로그인 userId={}", user.getId());
        return issueTokens(user, null);
    }

    /**
     * Refresh 토큰으로 새 토큰 한 쌍을 발급한다. 쓴 토큰은 그 자리에서 폐기되므로(재사용 불가) 응답으로 새 Refresh 토큰이 함께 내려간다. 사이에 정지된
     * 계정은 여기서 막힌다.
     */
    public AuthResult refresh(String refreshToken) {
        // 회원 조회가 실패해도(DB 장애) 토큰이 남아 다시 시도할 수 있도록, 먼저 읽고 조회한 뒤에 지운다.
        long userId =
                refreshTokenStore
                        .findSession(refreshToken)
                        .orElseThrow(AuthService::invalidRefreshToken)
                        .userId();
        Optional<User> found = userRepository.findById(userId);
        // 한 번만 쓰는 판정은 여기다. 같은 토큰으로 동시에 온 요청은 하나만 지난다.
        RefreshSession session =
                refreshTokenStore
                        .consumeSession(refreshToken)
                        .orElseThrow(AuthService::invalidRefreshToken);
        User user = found.orElseThrow(AuthService::invalidRefreshToken);
        // 탈퇴한 회원은 다른 기기에 남은 Refresh 토큰으로도 들어오지 못한다(토큰을 회원별로 모아 지울 수 없어 여기서 막는다).
        if (user.getAccountStatus() == AccountStatus.WITHDRAWN) {
            throw new BusinessException(AuthErrorCode.INVALID_REFRESH_TOKEN);
        }
        if (user.getAccountStatus() == AccountStatus.SUSPENDED) {
            throw new BusinessException(AuthErrorCode.ACCOUNT_SUSPENDED);
        }
        log.info("토큰 재발급 userId={}", user.getId());
        // 관리자가 2단계 인증을 마친 로그인이면 그 표시를 이어받는다. 코드를 입력한 시각은 늘리지 않으므로 정해진 시간이 지나면 표시가 빠진다.
        Instant mfaVerifiedAt =
                user.getRole() == Role.ADMIN && mfaSessions.isActive(session.mfaVerifiedAt())
                        ? session.mfaVerifiedAt()
                        : null;
        return issueTokens(user, mfaVerifiedAt);
    }

    private static BusinessException invalidRefreshToken() {
        return new BusinessException(AuthErrorCode.INVALID_REFRESH_TOKEN);
    }

    /** 이 기기의 Refresh 토큰을 폐기한다. 이미 만료됐거나 없는 토큰이어도 성공으로 처리한다. */
    public void logout(String refreshToken) {
        refreshTokenStore.revoke(refreshToken);
    }

    /**
     * 관리자가 2단계 인증 코드를 맞췄을 때, 그 인증이 표시된 새 토큰 한 쌍을 발급한다. 지금 쓰던 Refresh 토큰은 폐기하고(같은 로그인을 이어 가므로) 새 것으로
     * 바꾼다.
     */
    public AuthResult issueMfaTokens(User user, String previousRefreshToken) {
        refreshTokenStore.revoke(previousRefreshToken);
        return issueTokens(user, mfaSessions.now());
    }

    private AuthResult issueTokens(User user, Instant mfaVerifiedAt) {
        JwtService.AccessToken accessToken =
                jwtService.issueAccessToken(user, mfaVerifiedAt != null);
        String refreshToken = refreshTokenStore.issue(user.getId(), mfaVerifiedAt);
        return new AuthResult(AuthResponse.of(user, accessToken), refreshToken);
    }

    private static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
