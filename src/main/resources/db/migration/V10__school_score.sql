-- 학교 점수. 판이 저장될 때 학교의 승·패를 주간·시즌으로 쌓는다.

-- 시즌(분기). 그 분기의 첫 판이 저장될 때 만든다.
CREATE TABLE season (
    id        BIGINT      NOT NULL AUTO_INCREMENT,
    name      VARCHAR(20) NOT NULL COMMENT '예: 2026-Q4',
    starts_at DATETIME(6) NOT NULL COMMENT '서울 시각, 포함',
    ends_at   DATETIME(6) NOT NULL COMMENT '서울 시각, 미포함',
    PRIMARY KEY (id),
    CONSTRAINT uk_season_name UNIQUE (name),
    CONSTRAINT uk_season_starts_at UNIQUE (starts_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 학교의 기간별 승·패. period_start는 주면 그 주 월요일, 시즌이면 시즌 시작 날짜(서울).
CREATE TABLE university_score (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    university_id BIGINT      NOT NULL,
    period_kind   VARCHAR(10) NOT NULL COMMENT 'WEEK, SEASON',
    period_start  DATE        NOT NULL,
    wins          INT         NOT NULL DEFAULT 0,
    losses        INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_university_score_period UNIQUE (university_id, period_kind, period_start),
    KEY idx_university_score_period (period_kind, period_start),
    CONSTRAINT fk_university_score_university FOREIGN KEY (university_id) REFERENCES university (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 이 판이 이 회원의 학교 기록에 들어갔는지(1인당 상한을 셀 때 쓴다).
ALTER TABLE game_player
    ADD COLUMN school_counted BOOLEAN NOT NULL DEFAULT FALSE COMMENT '학교 기록에 반영했다';
