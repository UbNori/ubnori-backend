package com.ubnori.game.record;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GameRecordRepository extends JpaRepository<GameRecord, Long> {

    boolean existsByGameKey(String gameKey);

    Optional<GameRecord> findByGameKey(String gameKey);

    /** 그 회원이 참가한 판. 최근에 끝난 판부터이고, 시각이 같아도 페이지가 겹치지 않게 번호로 순서를 정한다. */
    @Query(
            """
            select g from GameRecord g
            where exists (
                select 1 from GamePlayerRecord p where p.gameId = g.id and p.userId = :userId)
            order by g.endedAt desc, g.id desc
            """)
    Page<GameRecord> findMine(@Param("userId") long userId, Pageable pageable);
}
