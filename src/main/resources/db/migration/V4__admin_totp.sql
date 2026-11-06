-- 관리자 2단계 인증(TOTP). 관리자 한 명당 한 줄이다.
-- 앱을 잃어버린 관리자의 복구는 운영자가 이 줄을 지워(DELETE) 다시 등록하게 하는 것이다.
CREATE TABLE admin_totp (
    user_id          BIGINT       NOT NULL,
    secret_encrypted VARCHAR(200) NOT NULL COMMENT '비밀키를 AES-GCM으로 암호화해 base64로 적은 값(키는 환경변수 MFA_ENCRYPTION_KEY)',
    enabled_at       DATETIME(6)  NULL COMMENT '등록을 마친 시각. NULL이면 등록 진행 중(코드를 아직 확인하지 않음)',
    last_used_step   BIGINT       NULL COMMENT '마지막으로 인정한 TOTP 시간 단위(30초). 같은 코드를 다시 쓰는 것을 막는다',
    created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id),
    CONSTRAINT fk_admin_totp_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
