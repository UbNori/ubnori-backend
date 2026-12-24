package com.ubnori.verification;

import com.ubnori.auth.AuthErrorCode;
import com.ubnori.consent.ConsentService;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.AccountAuthInfo;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.verification.VerificationFileInspector.InspectedFile;
import com.ubnori.verification.dto.VerificationApplyRequest;
import com.ubnori.verification.dto.VerificationStatusResponse;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class VerificationService {

    private final UserRepository userRepository;
    private final UniversityRepository universityRepository;
    private final VerificationRequestRepository requestRepository;
    private final VerificationDocumentRepository documentRepository;
    private final VerificationFileInspector fileInspector;
    private final ConsentService consentService;
    private final TransactionTemplate transactionTemplate;

    /**
     * 학적 인증을 신청한다. 반려 후 재제출은 새 신청이 된다.
     *
     * <ul>
     *   <li>인증 전이거나 반려된 회원: 최초 인증. 신청하면 계정이 심사 중(UNDER_REVIEW)이 된다.
     *   <li>인증을 마친(ACTIVE) 회원: 학적 상태 변경. 계정은 ACTIVE를 유지한다. 학교는 바꿀 수 없다.
     * </ul>
     *
     * <p>순서가 중요하다. S3에서 파일을 확인하고 해시를 계산하는 일은 느릴 수 있어 <b>트랜잭션 밖</b>에서 먼저 하고, 트랜잭션 안에서는 회원 행을 잠근 뒤
     * 상태를 다시 확인하고 저장만 한다. 그러면 S3가 느려도 DB 잠금이 길어지지 않고, 버튼을 두 번 눌러 동시에 들어와도 한 건만 저장된다.
     */
    public VerificationStatusResponse apply(Long userId, VerificationApplyRequest request) {
        // 곧 실패할 요청이면 S3를 읽기 전에 알린다. 잠그지 않은 확인이라 정확한 판단은 아래 트랜잭션 안에서 다시 한다.
        VerificationType expected =
                transactionTemplate.execute(
                        status ->
                                requireCanApply(
                                        userRepository
                                                .findById(userId)
                                                .orElseThrow(
                                                        () ->
                                                                new BusinessException(
                                                                        CommonErrorCode
                                                                                .UNAUTHORIZED)),
                                        request));
        // 증명서를 받기 전에 필수 약관 동의를 먼저 확인한다(동의 없이 개인정보를 받지 않는다).
        consentService.requireAllAgreed(userId);

        University university =
                universityRepository
                        .findById(request.universityId())
                        // 비활성 학교라도 그 학교 회원의 상태 변경(졸업 등)은 받는다.
                        .filter(u -> expected == VerificationType.STATUS_CHANGE || u.isActive())
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                VerificationErrorCode.INVALID_UNIVERSITY));

        List<String> keys = request.documentKeys();
        if (new HashSet<>(keys).size() != keys.size()) {
            throw new BusinessException(
                    VerificationErrorCode.INVALID_DOCUMENT, "같은 파일을 두 번 보낼 수 없습니다.");
        }
        List<InspectedFile> files =
                keys.stream().map(key -> fileInspector.inspect(userId, key)).toList();

        try {
            return transactionTemplate.execute(status -> save(userId, university, request, files));
        } catch (DataIntegrityViolationException e) {
            // 회원 행을 잠갔으므로 보통은 닿지 않는 안전장치다. 심사 대기 신청은 회원당 하나라는 DB 제약에 걸린 경우.
            throw new BusinessException(VerificationErrorCode.VERIFICATION_IN_REVIEW);
        }
    }

    /** 내 학적 인증 현황: 계정 상태와 가장 최근 신청(반려 사유 포함). */
    @Transactional(readOnly = true)
    public VerificationStatusResponse myStatus(Long userId) {
        return VerificationStatusResponse.of(
                currentStatus(userId),
                requestRepository.findFirstByUserIdOrderByIdDesc(userId).orElse(null));
    }

    private VerificationStatusResponse save(
            Long userId,
            University university,
            VerificationApplyRequest request,
            List<InspectedFile> files) {
        User user =
                userRepository
                        .findByIdForUpdate(userId)
                        .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
        VerificationType type = requireCanApply(user, request);

        if (documentRepository.existsByS3KeyIn(files.stream().map(InspectedFile::key).toList())) {
            throw new BusinessException(
                    VerificationErrorCode.INVALID_DOCUMENT, "이미 다른 신청에 쓴 파일입니다. 새로 올려 주세요.");
        }

        VerificationRequest saved =
                requestRepository.save(
                        VerificationRequest.builder()
                                .user(user)
                                .university(university)
                                .academicStatus(request.academicStatus())
                                .type(type)
                                .build());
        files.forEach(
                file ->
                        documentRepository.save(
                                VerificationDocument.builder()
                                        .verificationRequest(saved)
                                        .s3Key(file.key())
                                        .sha256(file.sha256())
                                        .build()));
        // 변경 신청은 심사하는 동안에도 게임을 할 수 있어야 하므로 계정 상태를 바꾸지 않는다.
        if (type == VerificationType.INITIAL) {
            user.submitVerification();
        }
        // 유일 제약 위반을 이 트랜잭션 안에서 바로 드러내기 위해 저장을 마친다.
        requestRepository.flush();
        return VerificationStatusResponse.of(user.getAccountStatus(), saved);
    }

    private AccountStatus currentStatus(Long userId) {
        return userRepository
                .findAuthInfoById(userId)
                .map(AccountAuthInfo::getAccountStatus)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
    }

    /** 지금 이 회원이 신청할 수 있는지 확인하고, 신청의 종류를 돌려준다. */
    private VerificationType requireCanApply(User user, VerificationApplyRequest request) {
        return switch (user.getAccountStatus()) {
            case PENDING_VERIFICATION, REJECTED -> VerificationType.INITIAL;
            case UNDER_REVIEW ->
                    throw new BusinessException(VerificationErrorCode.VERIFICATION_IN_REVIEW);
            case ACTIVE -> requireCanChangeStatus(user, request);
            case SUSPENDED -> throw new BusinessException(AuthErrorCode.ACCOUNT_SUSPENDED);
            case WITHDRAWN -> throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        };
    }

    private VerificationType requireCanChangeStatus(User user, VerificationApplyRequest request) {
        // 학교 없이 ACTIVE인 계정(DB에서 직접 만든 관리자 등)은 바꿀 학적 정보가 없다.
        if (user.getUniversity() == null) {
            throw new BusinessException(VerificationErrorCode.ALREADY_VERIFIED);
        }
        if (requestRepository
                .findByUserIdAndStatus(user.getId(), VerificationStatus.SUBMITTED)
                .isPresent()) {
            throw new BusinessException(VerificationErrorCode.VERIFICATION_IN_REVIEW);
        }
        if (!user.getUniversity().getId().equals(request.universityId())) {
            throw new BusinessException(VerificationErrorCode.UNIVERSITY_CHANGE_NOT_ALLOWED);
        }
        if (user.getAcademicStatus() == request.academicStatus()) {
            throw new BusinessException(VerificationErrorCode.SAME_ACADEMIC_STATUS);
        }
        return VerificationType.STATUS_CHANGE;
    }
}
