package com.ubnori.verification;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationDocumentRepository extends JpaRepository<VerificationDocument, Long> {

    /** 이미 어떤 신청에 붙은 파일 키가 있는지. 같은 파일을 두 번 쓰지 못하게 한다. */
    boolean existsByS3KeyIn(Collection<String> s3Keys);

    List<VerificationDocument> findByVerificationRequestIdOrderByIdAsc(Long verificationRequestId);

    /** 신청에 속한 문서. 다른 신청의 문서 번호로 열람하는 것을 막는 데 쓴다. */
    Optional<VerificationDocument> findByIdAndVerificationRequestId(
            Long id, Long verificationRequestId);
}
