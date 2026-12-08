-- 끝난 판의 기록. 진행 중인 판은 Redis에만 있고, 판이 끝나면 한 번에 넣는다.
-- V7은 db/reference(실제 학교 등록)가 쓴 번호다.

CREATE TABLE game (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    game_key       VARCHAR(36) NOT NULL COMMENT '대전에서 쓰던 판 번호(UUID)',
    mode           VARCHAR(20) NOT NULL COMMENT 'QUICK, FRIENDLY',
    end_reason     VARCHAR(30) NOT NULL COMMENT 'COMPLETED, IDLE_FORFEIT, ABSENT_FORFEIT',
    winner_user_id BIGINT      NOT NULL,
    started_at     DATETIME(6) NOT NULL,
    ended_at       DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    -- 여러 서버가 같은 판을 집어도 한 번만 저장된다
    CONSTRAINT uk_game_key UNIQUE (game_key),
    CONSTRAINT fk_game_winner FOREIGN KEY (winner_user_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE game_player (
    id              BIGINT      NOT NULL AUTO_INCREMENT,
    game_id         BIGINT      NOT NULL,
    user_id         BIGINT      NOT NULL,
    university_id   BIGINT      NULL COMMENT '저장할 때의 학교',
    seat            INT         NOT NULL,
    finished_pieces INT         NOT NULL COMMENT '낸 말 0~4',
    result          VARCHAR(10) NOT NULL COMMENT 'WIN, LOSE',
    PRIMARY KEY (id),
    CONSTRAINT uk_game_player_seat UNIQUE (game_id, seat),
    KEY idx_game_player_user (user_id, game_id),
    CONSTRAINT fk_game_player_game FOREIGN KEY (game_id) REFERENCES game (id),
    CONSTRAINT fk_game_player_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_game_player_university FOREIGN KEY (university_id) REFERENCES university (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE game_move (
    id                 BIGINT      NOT NULL AUTO_INCREMENT,
    game_id            BIGINT      NOT NULL,
    seq                BIGINT      NOT NULL COMMENT '그 행동으로 바뀐 상태 번호',
    seat               INT         NOT NULL,
    type               VARCHAR(10) NOT NULL COMMENT 'THROW, MOVE',
    throw_result       VARCHAR(10) NOT NULL COMMENT '던진 결과 또는 이동에 쓴 결과',
    piece_ids          VARCHAR(20) NULL,
    from_node          INT         NULL,
    to_node            INT         NULL COMMENT '났거나 대기로 돌아가면 비움',
    finished           BOOLEAN     NOT NULL,
    captured_piece_ids VARCHAR(20) NULL,
    auto               BOOLEAN     NOT NULL COMMENT '서버가 대신 했다',
    created_at         DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_game_move_seq UNIQUE (game_id, seq),
    CONSTRAINT fk_game_move_game FOREIGN KEY (game_id) REFERENCES game (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
