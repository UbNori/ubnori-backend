package com.ubnori.verification;

import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationRequestRepository extends JpaRepository<VerificationRequest, Long> {

    /** 회원의 가장 최근 신청. 학교 이름까지 함께 읽는다. */
    @EntityGraph(attributePaths = "university")
    Optional<VerificationRequest> findFirstByUserIdOrderByIdDesc(Long userId);
}
