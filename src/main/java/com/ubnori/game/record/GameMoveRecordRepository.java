package com.ubnori.game.record;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameMoveRecordRepository extends JpaRepository<GameMoveRecord, Long> {

    List<GameMoveRecord> findByGameIdOrderBySeq(Long gameId);
}
