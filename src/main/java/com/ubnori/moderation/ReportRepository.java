package com.ubnori.moderation;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<Report, Long> {

    /** 두 관리자가 같은 신고를 함께 처리하지 못하게 행을 잠그고 읽는다. 트랜잭션 안에서 써야 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Report r where r.id = :id")
    Optional<Report> findByIdForUpdate(@Param("id") Long id);

    boolean existsByReporterIdAndGameKey(Long reporterId, String gameKey);

    Page<Report> findByStatus(ReportStatus status, Pageable pageable);

    long countByTargetUserId(Long targetUserId);
}
