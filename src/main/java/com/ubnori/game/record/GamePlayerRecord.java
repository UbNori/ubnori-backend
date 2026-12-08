package com.ubnori.game.record;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 끝난 판의 한 사람({@code game_player}). */
@Getter
@Entity
@Table(name = "game_player")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GamePlayerRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long gameId;

    @Column(nullable = false)
    private Long userId;

    /** 저장할 때의 학교. 학교가 없는 계정이면 null. */
    private Long universityId;

    @Column(nullable = false)
    private int seat;

    @Column(nullable = false)
    private int finishedPieces;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private GameResult result;

    @Builder
    private GamePlayerRecord(
            Long gameId,
            Long userId,
            Long universityId,
            int seat,
            int finishedPieces,
            GameResult result) {
        this.gameId = gameId;
        this.userId = userId;
        this.universityId = universityId;
        this.seat = seat;
        this.finishedPieces = finishedPieces;
        this.result = result;
    }
}
