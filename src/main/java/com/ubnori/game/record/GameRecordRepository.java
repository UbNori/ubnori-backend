package com.ubnori.game.record;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameRecordRepository extends JpaRepository<GameRecord, Long> {

    boolean existsByGameKey(String gameKey);

    Optional<GameRecord> findByGameKey(String gameKey);
}
