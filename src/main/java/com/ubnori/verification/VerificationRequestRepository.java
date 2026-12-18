package com.ubnori.verification;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VerificationRequestRepository extends JpaRepository<VerificationRequest, Long> {

    /** 회원의 가장 최근 신청. 학교 이름까지 함께 읽는다. */
    @EntityGraph(attributePaths = "university")
    Optional<VerificationRequest> findFirstByUserIdOrderByIdDesc(Long userId);

    /** 회원의 해당 상태 신청. 심사 대기(SUBMITTED)는 회원당 하나뿐이다. */
    Optional<VerificationRequest> findByUserIdAndStatus(Long userId, VerificationStatus status);

    /** 상태별 신청 목록. 신청자와 학교를 함께 읽어(목록 한 번에) 항목마다 따로 조회하지 않는다. 정렬은 Pageable로 정한다. */
    @EntityGraph(attributePaths = {"user", "university"})
    Page<VerificationRequest> findByStatus(VerificationStatus status, Pageable pageable);

    /** 심사 화면용 상세. 신청자, 학교, 심사한 관리자를 함께 읽는다. */
    @EntityGraph(attributePaths = {"user", "university", "reviewedBy"})
    Optional<VerificationRequest> findDetailById(Long id);

    /** 심사하는 동안 같은 신청을 다른 관리자가 처리하지 못하게 행을 잠그고 읽는다. 트랜잭션 안에서 써야 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from VerificationRequest r where r.id = :id")
    Optional<VerificationRequest> findByIdForUpdate(@Param("id") Long id);
}
