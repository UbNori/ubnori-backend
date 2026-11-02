-- 학적 인증 신청, 증명서 파일, 관리자 감사 로그.
-- 신청은 회원당 여러 건일 수 있다(반려되면 새 신청으로 재제출하고, 지난 신청은 기록으로 남긴다).

CREATE TABLE verification_request (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    user_id            BIGINT       NOT NULL,
    university_id      BIGINT       NOT NULL COMMENT '신청자가 선택한 학교. 승인되면 users.university_id로 확정된다',
    academic_status    VARCHAR(20)  NOT NULL COMMENT 'ENROLLED, ON_LEAVE, GRADUATED. 승인되면 users.academic_status로 확정된다',
    status             VARCHAR(20)  NOT NULL DEFAULT 'SUBMITTED' COMMENT 'SUBMITTED, APPROVED, REJECTED',
    reject_reason_code VARCHAR(30)  NULL COMMENT 'UNREADABLE, SCHOOL_MISMATCH, WRONG_DOCUMENT_TYPE, ISSUE_DATE_EXPIRED, SUSPECTED_FORGERY, OTHER. 반려일 때만',
    reject_reason_memo VARCHAR(500) NULL COMMENT '반려 사유 보충 설명(기타일 때 필수로 쓸 예정)',
    reviewed_by        BIGINT       NULL COMMENT '심사한 관리자',
    reviewed_at        DATETIME(6)  NULL,
    -- 심사 대기(SUBMITTED) 신청이 있을 때만 회원 ID가 채워지는 열. 유일 제약과 함께 써서
    -- "회원당 심사 대기 신청은 하나"를 DB가 보장한다(두 번 눌러 동시에 제출해도 하나만 저장된다).
    -- MySQL에는 조건부 유일 인덱스가 없어 이렇게 한다.
    pending_user_id    BIGINT       GENERATED ALWAYS AS (CASE WHEN status = 'SUBMITTED' THEN user_id END) STORED,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_verification_one_pending_per_user UNIQUE (pending_user_id),
    -- 심사 대기 목록: 상태별로 오래된 순
    KEY idx_verification_status_created (status, created_at),
    -- 내 신청 내역: 가장 최근 신청부터
    KEY idx_verification_user_created (user_id, created_at),
    KEY idx_verification_university (university_id),
    KEY idx_verification_reviewed_by (reviewed_by),
    CONSTRAINT fk_verification_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_verification_university FOREIGN KEY (university_id) REFERENCES university (id),
    CONSTRAINT fk_verification_reviewer FOREIGN KEY (reviewed_by) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE verification_document (
    id                      BIGINT       NOT NULL AUTO_INCREMENT,
    verification_request_id BIGINT       NOT NULL,
    s3_key                  VARCHAR(500) NOT NULL COMMENT '증명서가 저장된 S3 객체 키(파기되면 객체는 지워지고 키만 남는다)',
    sha256                  CHAR(64)     NULL COMMENT '파일 해시(소문자 16진수). 중복 증명서 탐지용',
    purge_at                DATETIME(6)  NULL COMMENT '파기 예정 시각. 심사가 끝나면 정해진다',
    purged_at               DATETIME(6)  NULL COMMENT '실제로 파기한 시각',
    created_at              DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at              DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_verification_document_key UNIQUE (s3_key),
    KEY idx_verification_document_request (verification_request_id),
    -- 같은 파일을 다른 신청에 다시 올렸는지 찾는다
    KEY idx_verification_document_sha256 (sha256),
    -- 파기 배치: 파기 시각이 지났고 아직 파기하지 않은 것
    KEY idx_verification_document_purge (purged_at, purge_at),
    CONSTRAINT fk_verification_document_request FOREIGN KEY (verification_request_id) REFERENCES verification_request (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 관리자가 한 일의 기록. 쌓기만 하고 고치지 않으므로 updated_at이 없다.
CREATE TABLE admin_audit_log (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    admin_id    BIGINT       NOT NULL,
    action      VARCHAR(40)  NOT NULL COMMENT 'VIEW_DOCUMENT, APPROVE_VERIFICATION, REJECT_VERIFICATION',
    target_type VARCHAR(30)  NOT NULL COMMENT '대상 종류(예: VERIFICATION_REQUEST, VERIFICATION_DOCUMENT)',
    target_id   BIGINT       NOT NULL,
    detail      VARCHAR(500) NULL,
    created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_audit_admin_created (admin_id, created_at),
    KEY idx_audit_target (target_type, target_id),
    CONSTRAINT fk_audit_admin FOREIGN KEY (admin_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
