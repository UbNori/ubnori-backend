package com.ubnori.ranking;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SeasonRepository extends JpaRepository<Season, Long> {

    /** 그 시각이 속한 시즌. */
    @Query("select s from Season s where s.startsAt <= :at and s.endsAt > :at")
    Optional<Season> findContaining(@Param("at") LocalDateTime at);

    /**
     * {@link #findContaining}과 같지만 잠금 읽기라서 가장 최근에 커밋된 값을 본다. 저장 트랜잭션은 이미 다른 것을 읽어 읽기 시점이 정해졌을 수 있고,
     * 그 뒤에 다른 서버가 만든 시즌은 일반 읽기로는 보이지 않는다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from Season s where s.startsAt <= :at and s.endsAt > :at")
    Optional<Season> lockContaining(@Param("at") LocalDateTime at);

    /** 이미 있으면 아무것도 하지 않는다. 동시에 만들어도 예외가 나지 않아 부른 트랜잭션이 망가지지 않는다. */
    @Modifying
    @Query(
            value =
                    "INSERT INTO season (name, starts_at, ends_at) VALUES (:name, :startsAt, :endsAt)"
                            + " ON DUPLICATE KEY UPDATE id = id",
            nativeQuery = true)
    void insertIfAbsent(
            @Param("name") String name,
            @Param("startsAt") LocalDateTime startsAt,
            @Param("endsAt") LocalDateTime endsAt);
}
