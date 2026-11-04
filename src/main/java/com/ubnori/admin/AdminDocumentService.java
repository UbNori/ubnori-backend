package com.ubnori.admin;

import com.ubnori.admin.dto.DocumentViewUrlResponse;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.storage.StorageProperties;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationDocumentRepository;
import com.ubnori.verification.VerificationErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

@Service
@RequiredArgsConstructor
public class AdminDocumentService {

    static final String TARGET_TYPE = "VERIFICATION_DOCUMENT";

    private final VerificationDocumentRepository documentRepository;
    private final AdminAuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final S3Presigner presigner;
    private final StorageProperties properties;

    /**
     * 증명서 열람용 임시 링크를 만들고 열람 기록을 남긴다.
     *
     * <p>기록과 링크 발급은 <b>한 트랜잭션</b>이다. 기록이 저장되지 않으면 링크는 나가지 않고, 링크를 만들다 실패하면 기록도 남지 않는다. 그래서 "링크가
     * 나갔는데 기록이 없는" 일이 생기지 않는다. 링크 서명은 서버 안에서 계산하므로(S3에 연결하지 않음) 이 트랜잭션이 느려지지 않는다.
     *
     * @param ipAddress 요청을 보낸 IP(알 수 없으면 null)
     */
    @Transactional
    public DocumentViewUrlResponse issueViewUrl(
            Long adminId, Long requestId, Long documentId, String ipAddress) {
        // 신청 번호와 문서 번호가 짝이 맞아야 한다. 다른 신청의 문서를 번호만으로 열 수 없게 한다.
        VerificationDocument document =
                documentRepository
                        .findByIdAndVerificationRequestId(documentId, requestId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                CommonErrorCode.NOT_FOUND, "증명서를 찾을 수 없습니다."));
        if (document.getPurgedAt() != null) {
            throw new BusinessException(VerificationErrorCode.DOCUMENT_PURGED);
        }

        User admin = userRepository.getReferenceById(adminId);
        auditLogRepository.save(
                AdminAuditLog.builder()
                        .admin(admin)
                        .action(AuditAction.VIEW_DOCUMENT)
                        .targetType(TARGET_TYPE)
                        .targetId(documentId)
                        .detail("신청 #" + requestId)
                        .ipAddress(ipAddress)
                        .build());
        // 기록을 이 트랜잭션에서 확실히 저장한 뒤 링크를 만든다.
        auditLogRepository.flush();

        String contentType = document.contentType();
        PresignedGetObjectRequest presigned =
                presigner.presignGetObject(
                        GetObjectPresignRequest.builder()
                                .signatureDuration(properties.viewUrlTtl())
                                .getObjectRequest(
                                        GetObjectRequest.builder()
                                                .bucket(properties.bucket())
                                                .key(document.getS3Key())
                                                // 파일이 스스로 밝히는 종류를 믿지 않고 우리가 아는 종류로 열게 하고, 내려받기 대신
                                                // 화면에서 보게 한다.
                                                .responseContentType(contentType)
                                                .responseContentDisposition("inline")
                                                .build())
                                .build());
        return new DocumentViewUrlResponse(
                presigned.url().toString(), contentType, presigned.expiration());
    }
}
