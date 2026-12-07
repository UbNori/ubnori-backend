-- symbol_key: 저장소의 심볼 객체 키(symbols/{SHA-256}.png). null이면 심볼 없음.
-- symbol_blocked: 학교가 사용 중단을 요청한 경우 TRUE. 심볼을 보여 주지 않고 가져오기도 건너뛴다.
ALTER TABLE university
    ADD COLUMN symbol_key VARCHAR(100) NULL,
    ADD COLUMN symbol_blocked BOOLEAN NOT NULL DEFAULT FALSE;
