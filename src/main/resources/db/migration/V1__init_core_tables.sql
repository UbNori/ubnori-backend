-- 윱놀이 핵심 테이블: 학교, 마스코트, 회원, 소셜 계정
-- 회원 테이블은 MySQL 예약어 충돌을 피하려고 users로 둔다.

CREATE TABLE university (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    name          VARCHAR(100) NOT NULL,
    short_name    VARCHAR(30)  NOT NULL,
    domain        VARCHAR(100) NULL COMMENT '학교 이메일 도메인 (예: ac.kr 인증용)',
    primary_color VARCHAR(7)   NOT NULL COMMENT '#RRGGBB',
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_university_name UNIQUE (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE mascot (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    university_id    BIGINT       NOT NULL,
    name             VARCHAR(50)  NOT NULL,
    image_url        VARCHAR(500) NOT NULL,
    piece_sprite_url VARCHAR(500) NOT NULL,
    created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_mascot_university (university_id),
    CONSTRAINT fk_mascot_university FOREIGN KEY (university_id) REFERENCES university (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE users (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    email           VARCHAR(255) NOT NULL,
    password_hash   VARCHAR(100) NULL COMMENT '소셜 로그인 전용 계정은 NULL',
    nickname        VARCHAR(30)  NOT NULL,
    university_id   BIGINT       NULL COMMENT '인증 승인 시 확정',
    academic_status VARCHAR(20)  NULL COMMENT 'ENROLLED, ON_LEAVE, GRADUATED (인증 승인 시 확정)',
    account_status  VARCHAR(30)  NOT NULL DEFAULT 'PENDING_VERIFICATION' COMMENT 'PENDING_VERIFICATION, UNDER_REVIEW, ACTIVE, REJECTED, SUSPENDED',
    role            VARCHAR(20)  NOT NULL DEFAULT 'USER' COMMENT 'USER, ADMIN',
    mmr             INT          NOT NULL DEFAULT 1000,
    created_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT uk_users_nickname UNIQUE (nickname),
    KEY idx_users_university (university_id),
    KEY idx_users_account_status (account_status),
    CONSTRAINT fk_users_university FOREIGN KEY (university_id) REFERENCES university (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE social_account (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    user_id          BIGINT       NOT NULL,
    provider         VARCHAR(20)  NOT NULL COMMENT 'KAKAO, GOOGLE',
    provider_user_id VARCHAR(100) NOT NULL,
    created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_social_provider_user UNIQUE (provider, provider_user_id),
    KEY idx_social_user (user_id),
    CONSTRAINT fk_social_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
