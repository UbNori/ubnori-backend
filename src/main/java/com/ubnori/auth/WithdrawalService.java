package com.ubnori.auth;

import com.ubnori.game.state.ActiveGames;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.time.Times;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.user.UserWithdrawnEvent;
import com.ubnori.verification.DocumentPurger;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationDocumentRepository;
import com.ubnori.verification.VerificationRequestRepository;
import com.ubnori.verification.VerificationStatus;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 회원 탈퇴. 회원 행을 잠그고 한 트랜잭션에서 비밀번호를 확인한 뒤 개인정보를 익명화한다. 대기열·방 정리는 커밋 뒤에 이벤트를 받는 쪽이 맡고, 증명서 파일은 커밋이 끝난
 * 뒤 이 서비스가 바로 지운다.
 *
 * <p>파기를 커밋 뒤 이벤트 리스너에서 하지 않는 이유: 그 자리에서는 이미 끝난 트랜잭션에 새 트랜잭션이 합쳐져 파기 배치의 행 잠금이 실패한다. 그래서 이 메서드 전체에는
 * 트랜잭션을 걸지 않고, 본 처리만 {@link TransactionTemplate}으로 묶는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WithdrawalService {

    /** BCrypt는 72바이트까지만 읽는다. 그보다 긴 입력은 비교하지 않고 틀린 것으로 처리한다. */
    private static final int BCRYPT_MAX_BYTES = 72;

    private static final String CLOSE_MEMO = "회원 탈퇴";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final ActiveGames activeGames;
    private final VerificationRequestRepository requests;
    private final VerificationDocumentRepository documents;
    private final ApplicationEventPublisher events;
    private final DocumentPurger purger;
    private final TransactionTemplate transactionTemplate;

    public void withdraw(long userId, String password) {
        transactionTemplate.executeWithoutResult(status -> anonymize(userId, password));
        purgeDocuments(userId);
    }

    private void anonymize(long userId, String password) {
        User user =
                users.findByIdForUpdate(userId)
                        .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
        // 같은 요청이 겹쳐 앞의 요청이 먼저 탈퇴를 마쳤다.
        if (user.getAccountStatus() == AccountStatus.WITHDRAWN) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        }
        if (!passwordMatches(user, password)) {
            throw new BusinessException(AuthErrorCode.WITHDRAW_PASSWORD_MISMATCH);
        }
        if (user.getRole() == Role.ADMIN) {
            throw new BusinessException(AuthErrorCode.WITHDRAW_ADMIN_NOT_ALLOWED);
        }
        if (activeGames.find(userId).isPresent()) {
            throw new BusinessException(AuthErrorCode.WITHDRAW_GAME_IN_PROGRESS);
        }

        LocalDateTime now = Times.now();
        // 심사 대기 신청을 두면 관리자 목록에 탈퇴한 사람이 남고, 승인하려 하면 상태 때문에 실패한다.
        requests.findByUserIdAndStatus(userId, VerificationStatus.SUBMITTED)
                .ifPresent(request -> request.reject(null, RejectReason.OTHER, CLOSE_MEMO, now));
        documents.findByVerificationRequestUserId(userId).forEach(d -> d.forget(now));
        user.withdraw();
        events.publishEvent(new UserWithdrawnEvent(userId));
        log.info("회원 탈퇴 userId={}", userId);
    }

    /** 파일 삭제가 실패해도 탈퇴는 그대로다. 파기 시각이 이미 지금으로 당겨져 있어 다음 정해진 배치가 이어서 지운다. */
    private void purgeDocuments(long userId) {
        try {
            purger.purgeDue(Times.now());
        } catch (RuntimeException e) {
            log.warn("탈퇴한 회원의 증명서를 바로 지우지 못했습니다. 다음 파기 배치가 이어서 지웁니다. userId={}", userId, e);
        }
    }

    private boolean passwordMatches(User user, String password) {
        String hash = user.getPasswordHash();
        if (hash == null || hash.isBlank()) {
            return false;
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            return false;
        }
        return passwordEncoder.matches(password, hash);
    }
}
