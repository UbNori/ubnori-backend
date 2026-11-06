package com.ubnori.consent;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserConsentRepository extends JpaRepository<UserConsent, Long> {

    List<UserConsent> findByUserId(Long userId);

    /**
     * 동의를 저장한다. 같은 회원·종류·버전이 이미 있으면 건너뛴다(INSERT IGNORE). 버튼을 두 번 눌러 동시에 들어와도 한 건만 남고 오류가 나지 않으며, 맨
     * 처음 동의 시각이 그대로 보존된다.
     */
    @Modifying
    @Query(
            value =
                    "INSERT IGNORE INTO user_consent (user_id, consent_type, version, consented_at)"
                            + " VALUES (:userId, :type, :version, :at)",
            nativeQuery = true)
    void insertIfAbsent(
            @Param("userId") Long userId,
            @Param("type") String type,
            @Param("version") String version,
            @Param("at") LocalDateTime at);
}
