-- 약관·개인정보 수집 동의 이력. 쌓기만 하고 고치지 않는다(법적으로 '누가 언제 어떤 버전에 동의했는지'가 남아야 하므로
-- 수정·삭제 없이 새 버전에 다시 동의하면 새 행을 더한다). 그래서 updated_at이 없다.

CREATE TABLE user_consent (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    user_id      BIGINT      NOT NULL,
    consent_type VARCHAR(30) NOT NULL COMMENT 'TERMS_OF_SERVICE, PRIVACY_POLICY, DOCUMENT_COLLECTION',
    version      VARCHAR(20) NOT NULL COMMENT '동의한 문서의 버전(서버가 정한 현재 버전과 같아야 저장된다)',
    consented_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    -- 같은 문서 같은 버전에 두 번 동의해도 한 건만 남는다(버튼을 두 번 눌러도 안전)
    CONSTRAINT uk_user_consent UNIQUE (user_id, consent_type, version),
    CONSTRAINT fk_user_consent_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
