-- 관리자 행동 기록에 접속 IP를 남긴다(증명서 열람 등). IPv6 최대 길이는 45자.
-- IP를 알 수 없는 행동(배치 등)도 있을 수 있어 NULL을 허용한다.
ALTER TABLE admin_audit_log
    ADD COLUMN ip_address VARCHAR(45) NULL COMMENT '요청을 보낸 IP' AFTER detail;
