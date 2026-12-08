package com.ubnori.game.record;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GamePlayerRecordRepository extends JpaRepository<GamePlayerRecord, Long> {

    List<GamePlayerRecord> findByGameIdInOrderBySeat(Collection<Long> gameIds);
}
