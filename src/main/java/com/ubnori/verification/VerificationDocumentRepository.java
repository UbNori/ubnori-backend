package com.ubnori.verification;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationDocumentRepository extends JpaRepository<VerificationDocument, Long> {

    /** 이미 어떤 신청에 붙은 파일 키가 있는지. 같은 파일을 두 번 쓰지 못하게 한다. */
    boolean existsByS3KeyIn(Collection<String> s3Keys);

    List<VerificationDocument> findByVerificationRequestIdOrderByIdAsc(Long verificationRequestId);
}
