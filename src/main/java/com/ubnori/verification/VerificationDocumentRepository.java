package com.ubnori.verification;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;

public interface VerificationDocumentRepository extends JpaRepository<VerificationDocument, Long> {

    /** 이미 어떤 신청에 붙은 파일 키가 있는지. 같은 파일을 두 번 쓰지 못하게 한다. */
    boolean existsByS3KeyIn(Collection<String> s3Keys);

    List<VerificationDocument> findByVerificationRequestIdOrderByIdAsc(Long verificationRequestId);

    /** 신청에 속한 문서. 다른 신청의 문서 번호로 열람하는 것을 막는 데 쓴다. */
    Optional<VerificationDocument> findByIdAndVerificationRequestId(
            Long id, Long verificationRequestId);

    /**
     * 파기할 문서를 번호 순으로 하나 잠그고 읽는다: 파기 예정 시각이 지났고 아직 파기하지 않았으며 번호가 afterId보다 큰 것. 이미 다른 곳(다른 서버·다른
     * 실행)이 잠근 행은 기다리지 않고 건너뛰어({@code SKIP LOCKED}, 힌트 -2) 같은 문서를 두 번 처리하지 않는다. 트랜잭션 안에서 써야 한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    Optional<VerificationDocument>
            findFirstByPurgedAtIsNullAndPurgeAtLessThanEqualAndIdGreaterThanOrderByIdAsc(
                    LocalDateTime now, Long afterId);
}
