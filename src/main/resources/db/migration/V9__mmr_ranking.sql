-- 개인 MMR(#31). 판마다의 증감과, 랭킹에 올릴 회원을 가리는 판 수를 남긴다.

ALTER TABLE game_player
    ADD COLUMN mmr_delta INT NULL COMMENT '이 판의 MMR 증감. 점수에 넣지 않은 판은 NULL';

ALTER TABLE users
    ADD COLUMN rated_games INT NOT NULL DEFAULT 0 COMMENT 'MMR에 반영한 판 수',
    ADD KEY idx_users_ranking (account_status, mmr),
    ADD KEY idx_users_school_ranking (university_id, account_status, mmr);
