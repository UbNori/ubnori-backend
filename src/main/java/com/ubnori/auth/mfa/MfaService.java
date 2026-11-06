package com.ubnori.auth.mfa;

import com.ubnori.admin.AdminAuditLog;
import com.ubnori.admin.AdminAuditLogRepository;
import com.ubnori.admin.AuditAction;
import com.ubnori.auth.AuthService;
import com.ubnori.auth.dto.AuthResult;
import com.ubnori.auth.dto.MfaSetupResponse;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.time.Times;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 관리자 2단계 인증(TOTP): 등록(setup → enable)과 로그인 뒤 코드 확인(verify). */
@Slf4j
@Service
@RequiredArgsConstructor
public class MfaService {

    static final String TARGET_TYPE = "ADMIN_TOTP";

    /** 기기 시계가 조금 어긋나도 되도록 앞뒤 한 단위(±30초)까지 맞는 것으로 본다. */
    private static final int WINDOW = 1;

    private final AdminTotpRepository totpRepository;
    private final UserRepository userRepository;
    private final TotpSecretCipher cipher;
    private final MfaAttemptLimiter limiter;
    private final MfaProperties properties;
    private final AuthService authService;
    private final AdminAuditLogRepository auditLogRepository;
    private final Clock clock;

    /**
     * 등록을 시작한다: 새 비밀키를 만들어(암호화해 저장) 앱에 넣을 정보를 준다. 아직 켜진 것이 아니라서, 코드를 확인({@link #enable})하기 전에는 관리자
     * API가 열리지 않는다. 등록 진행 중에 다시 부르면 비밀키를 새로 받는다. 이미 등록을 마쳤으면 거절한다(바꾸려면 운영자가 초기화해야 한다).
     */
    @Transactional
    public MfaSetupResponse setup(Long adminId) {
        User admin = loadUser(adminId);
        AdminTotp existing = totpRepository.findById(adminId).orElse(null);
        if (existing != null && existing.isEnabled()) {
            throw new BusinessException(MfaErrorCode.MFA_ALREADY_ENABLED);
        }
        byte[] secret = Totp.newSecret();
        String encrypted = cipher.encrypt(secret, adminId);
        if (existing == null) {
            totpRepository.save(AdminTotp.pending(adminId, encrypted));
        } else {
            existing.replaceSecret(encrypted);
        }
        return new MfaSetupResponse(
                Totp.toBase32(secret),
                Totp.otpauthUri(properties.issuer(), admin.getEmail(), secret));
    }

    /**
     * 앱이 만든 코드를 확인해 등록을 마치고, 이 로그인을 2단계 인증을 마친 것으로 만든다(새 토큰을 발급).
     *
     * @param refreshToken 지금 로그인의 Refresh 토큰(쿠키). 새 토큰으로 바꿔 이어 간다.
     */
    @Transactional
    public AuthResult enable(Long adminId, String code, String refreshToken, String ipAddress) {
        AdminTotp totp =
                totpRepository
                        .findById(adminId)
                        .orElseThrow(() -> new BusinessException(MfaErrorCode.MFA_NOT_SET_UP));
        if (totp.isEnabled()) {
            throw new BusinessException(MfaErrorCode.MFA_ALREADY_ENABLED);
        }
        long step = acceptedStep(adminId, totp, code);
        totp.enable(Times.now());
        consumeStep(adminId, step);
        return finish(adminId, AuditAction.ENABLE_MFA, refreshToken, ipAddress);
    }

    /**
     * 등록을 마친 관리자가 로그인 뒤 코드를 입력해 관리자 API를 열고, 이 로그인을 2단계 인증을 마친 것으로 만든다. 같은 코드는 다시 쓸 수 없고, 여러 번 틀리면
     * 잠깐 잠긴다.
     */
    @Transactional
    public AuthResult verify(Long adminId, String code, String refreshToken, String ipAddress) {
        AdminTotp totp =
                totpRepository
                        .findById(adminId)
                        .filter(AdminTotp::isEnabled)
                        .orElseThrow(() -> new BusinessException(MfaErrorCode.MFA_SETUP_REQUIRED));
        long step = acceptedStep(adminId, totp, code);
        consumeStep(adminId, step);
        return finish(adminId, AuditAction.VERIFY_MFA, refreshToken, ipAddress);
    }

    /** 잠겨 있으면 거절하고, 코드가 맞는 시간 단위를 돌려준다. 틀리면 실패로 세고 거절한다. */
    private long acceptedStep(Long adminId, AdminTotp totp, String code) {
        limiter.checkNotLocked(adminId);
        byte[] secret = cipher.decrypt(totp.getSecretEncrypted(), adminId);
        long step = Totp.match(secret, code, clock.instant(), WINDOW);
        if (step < 0) {
            limiter.recordFailure(adminId);
            log.warn("2단계 인증 코드가 틀렸습니다. userId={}", adminId);
            throw new BusinessException(MfaErrorCode.INVALID_MFA_CODE);
        }
        return step;
    }

    /** 이 코드(시간 단위)를 쓴 것으로 기록한다. 이미 쓴 코드면 거절하고 실패로 센다(가로채서 다시 보내는 공격). */
    private void consumeStep(Long adminId, long step) {
        if (totpRepository.advanceStep(adminId, step) == 0) {
            limiter.recordFailure(adminId);
            log.warn("이미 쓴 2단계 인증 코드입니다. userId={}", adminId);
            throw new BusinessException(MfaErrorCode.INVALID_MFA_CODE);
        }
    }

    private AuthResult finish(Long adminId, AuditAction action, String refreshToken, String ip) {
        limiter.clear(adminId);
        User admin = loadUser(adminId);
        auditLogRepository.save(
                AdminAuditLog.builder()
                        .admin(admin)
                        .action(action)
                        .targetType(TARGET_TYPE)
                        .targetId(adminId)
                        .ipAddress(ip)
                        .build());
        return authService.issueMfaTokens(admin, refreshToken);
    }

    private User loadUser(Long id) {
        return userRepository
                .findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
    }
}
