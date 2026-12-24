-- 인증 신청의 종류. 변경 신청은 인증을 마친(ACTIVE) 회원이 학적 상태를 바꾸려고 낸다(#75). 지금까지의 신청은 모두 최초 인증이다.
ALTER TABLE verification_request
    ADD COLUMN request_type VARCHAR(20) NOT NULL DEFAULT 'INITIAL' COMMENT 'INITIAL, STATUS_CHANGE' AFTER academic_status;
