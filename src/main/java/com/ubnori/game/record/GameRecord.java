package com.ubnori.game.record;

import com.ubnori.game.engine.GameEvent;
import com.ubnori.game.state.GameMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 끝난 판 하나({@code game}). 한 번 넣으면 고치지 않는다. */
@Getter
@Entity
@Table(name = "game")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 36)
    private String gameKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GameMode mode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private GameEvent.GameOver.Reason endReason;

    @Column(nullable = false)
    private Long winnerUserId;

    @Column(nullable = false)
    private LocalDateTime startedAt;

    @Column(nullable = false)
    private LocalDateTime endedAt;

    @Builder
    private GameRecord(
            String gameKey,
            GameMode mode,
            GameEvent.GameOver.Reason endReason,
            Long winnerUserId,
            LocalDateTime startedAt,
            LocalDateTime endedAt) {
        this.gameKey = gameKey;
        this.mode = mode;
        this.endReason = endReason;
        this.winnerUserId = winnerUserId;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
    }
}
