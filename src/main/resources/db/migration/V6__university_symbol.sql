-- 저장소의 심볼 객체 키(symbols/{SHA-256}.png). null이면 심볼 없음.
ALTER TABLE university ADD COLUMN symbol_key VARCHAR(100) NULL;
