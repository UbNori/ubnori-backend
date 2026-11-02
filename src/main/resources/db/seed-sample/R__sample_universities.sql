-- 개발용 임시 학교·마스코트. local, dev 프로파일에서만 적용되고 운영에는 들어가지 않는다.
-- 반복 실행 마이그레이션(R__)이라 이 파일을 고치면 다음 기동 때 다시 실행되며, 몇 번 실행해도 같은 결과가 되게 만들었다.
-- 이미지 파일(/mascots/...)은 아직 없다. 프런트의 public/mascots 또는 S3·CloudFront에 올려야 보인다.
-- 실제 참여 학교는 출시 전에 일반 마이그레이션(db/migration)으로 등록한다.

INSERT INTO university (name, short_name, domain, primary_color, active)
VALUES ('샘플대학교 한울', '한울', NULL, '#C1272D', TRUE),
       ('샘플대학교 새빛', '새빛', NULL, '#1D4ED8', TRUE),
       ('샘플대학교 푸른', '푸른', NULL, '#0F766E', TRUE) AS new
ON DUPLICATE KEY UPDATE short_name = new.short_name,
                        primary_color = new.primary_color,
                        active = new.active;

-- 마스코트는 지우고 다시 넣는다. 샘플 학교의 것만 건드린다.
DELETE m
FROM mascot m
         JOIN university u ON u.id = m.university_id
WHERE u.name IN ('샘플대학교 한울', '샘플대학교 새빛', '샘플대학교 푸른');

INSERT INTO mascot (university_id, name, image_url, piece_sprite_url)
SELECT u.id, s.mascot_name, s.image_url, s.piece_sprite_url
FROM university u
         JOIN (SELECT '샘플대학교 한울' AS university_name,
                      '한울이'          AS mascot_name,
                      '/mascots/sample-hanul.svg'       AS image_url,
                      '/mascots/sample-hanul-piece.svg' AS piece_sprite_url
               UNION ALL
               SELECT '샘플대학교 새빛', '새빛이', '/mascots/sample-saebit.svg', '/mascots/sample-saebit-piece.svg'
               UNION ALL
               SELECT '샘플대학교 푸른', '푸르미', '/mascots/sample-pureun.svg', '/mascots/sample-pureun-piece.svg') s
              ON s.university_name = u.name;
