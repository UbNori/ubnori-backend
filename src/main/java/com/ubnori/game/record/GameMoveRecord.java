package com.ubnori.game.record;

import com.ubnori.game.engine.YutResult;
import com.ubnori.game.state.GameLogEntry;
import com.ubnori.global.time.Times;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 던지기나 이동 한 번({@code game_move}). */
@Getter
@Entity
@Table(name = "game_move")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameMoveRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long gameId;

    @Column(nullable = false)
    private long seq;

    @Column(nullable = false)
    private int seat;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private GameLogEntry.Kind type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private YutResult throwResult;

    @Convert(converter = PieceIdsConverter.class)
    @Column(length = 20)
    private List<Integer> pieceIds;

    private Integer fromNode;

    private Integer toNode;

    @Column(nullable = false)
    private boolean finished;

    @Convert(converter = PieceIdsConverter.class)
    @Column(length = 20)
    private List<Integer> capturedPieceIds;

    @Column(nullable = false)
    private boolean auto;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    /** 수 기록의 던지기·이동 항목을 옮긴다. */
    static GameMoveRecord of(Long gameId, GameLogEntry entry) {
        GameMoveRecord move = new GameMoveRecord();
        move.gameId = gameId;
        move.seq = entry.seq();
        move.seat = entry.seat();
        move.type = entry.kind();
        move.throwResult = entry.result();
        move.pieceIds = entry.pieceIds();
        move.fromNode = entry.fromNode();
        move.toNode = entry.toNode();
        move.finished = entry.finished();
        move.capturedPieceIds = entry.capturedPieceIds();
        move.auto = entry.auto();
        move.createdAt = Times.toSeoul(entry.at());
        return move;
    }
}
