-- 상대 신고(#33)와 회원 정지.

ALTER TABLE users
    ADD COLUMN status_before_suspension VARCHAR(30) NULL COMMENT '정지를 해제할 때 돌려놓을 상태';

CREATE TABLE report (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    reporter_id    BIGINT       NOT NULL,
    target_user_id BIGINT       NOT NULL,
    game_key       VARCHAR(36)  NOT NULL COMMENT '신고한 판의 번호(UUID)',
    reason         VARCHAR(30)  NOT NULL COMMENT 'OFFENSIVE_NICKNAME, BAD_MANNERS, CHEATING, IMPERSONATION, OTHER',
    memo           VARCHAR(500) NULL,
    status         VARCHAR(20)  NOT NULL COMMENT 'OPEN, RESOLVED, DISMISSED',
    action         VARCHAR(30)  NULL COMMENT 'SUSPEND, RESET_NICKNAME. 조치한 때만',
    handled_by     BIGINT       NULL,
    handled_at     DATETIME(6)  NULL,
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    -- 한 판의 상대는 한 번만 신고한다(동시에 눌러도 하나만 저장된다)
    CONSTRAINT uk_report_reporter_game UNIQUE (reporter_id, game_key),
    -- 대기 목록: 상태별로 오래된 순
    KEY idx_report_status_created (status, created_at),
    KEY idx_report_target (target_user_id),
    CONSTRAINT fk_report_reporter FOREIGN KEY (reporter_id) REFERENCES users (id),
    CONSTRAINT fk_report_target FOREIGN KEY (target_user_id) REFERENCES users (id),
    CONSTRAINT fk_report_handler FOREIGN KEY (handled_by) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
