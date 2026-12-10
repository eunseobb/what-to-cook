-- 부하 테스트(F7-3)용 대량 더미 데이터. 사용법은 docs/performance/dummy-data.md
--   psql -h localhost -p 5432 -U whattocook -d whattocook -v ON_ERROR_STOP=1 -f scripts/load-test/dummy-data.sql
--   규모 조절: -v users=10000 -v recipes=100000 -v ai_sets=2000
-- 전제: local 프로파일로 앱을 한 번 띄워 Flyway 마이그레이션과 재료 마스터 시드가 들어가 있어야 한다.
-- 다시 실행하면 이 스크립트가 기록한 ID로 이전 더미 데이터를 정리한다.
-- 시간은 앱과 같이 UTC로 저장한다(hibernate.jdbc.time_zone: UTC).

\if :{?users}
\else
\set users 10000
\endif
\if :{?recipes}
\else
\set recipes 100000
\endif
\if :{?ai_sets}
\else
\set ai_sets 2000
\endif

\timing on
BEGIN;
SELECT setseed(0.42); -- 같은 규모면 같은 데이터가 나온다

DO $$
BEGIN
    IF (SELECT count(*) FROM ingredient WHERE NOT is_pantry_staple) < 20 THEN
        RAISE EXCEPTION '재료 마스터가 비어 있다. local 프로파일로 앱을 한 번 띄워 시드를 적재한 뒤 실행한다.';
    END IF;
END $$;

-- 생성과 정리를 같은 트랜잭션으로 묶고 동시에 두 번 실행하지 않도록 직렬화한다.
SELECT pg_advisory_xact_lock(hashtext('wtc-load-test-dummy-data'));
CREATE TABLE IF NOT EXISTS load_test_dummy_user (
    id bigint PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS load_test_dummy_recipe (
    id bigint PRIMARY KEY REFERENCES recipe (id) ON DELETE CASCADE
);

-- 1. 이전 더미 데이터 정리. k6가 더미 사용자로 만든 레시피·댓글·좋아요도 함께 지운다.
CREATE TEMP TABLE old_user ON COMMIT DROP AS
SELECT id FROM load_test_dummy_user;
CREATE TEMP TABLE old_recipe ON COMMIT DROP AS
SELECT id FROM load_test_dummy_recipe
UNION
SELECT id FROM recipe WHERE author_id IN (SELECT id FROM old_user);
CREATE TEMP TABLE old_comment ON COMMIT DROP AS
SELECT id FROM comment
WHERE recipe_id IN (SELECT id FROM old_recipe) OR user_id IN (SELECT id FROM old_user);
DELETE FROM comment WHERE id IN (SELECT id FROM old_comment) OR parent_id IN (SELECT id FROM old_comment);
DELETE FROM report WHERE reporter_id IN (SELECT id FROM old_user);
CREATE TEMP TABLE affected_recipe_likes ON COMMIT DROP AS
SELECT DISTINCT recipe_id FROM recipe_like WHERE user_id IN (SELECT id FROM old_user);
DELETE FROM recipe_like WHERE user_id IN (SELECT id FROM old_user) OR recipe_id IN (SELECT id FROM old_recipe);
DELETE FROM recipe_bookmark WHERE user_id IN (SELECT id FROM old_user) OR recipe_id IN (SELECT id FROM old_recipe);
DELETE FROM recipe WHERE id IN (SELECT id FROM old_recipe); -- 재료·단계·태그는 ON DELETE CASCADE
DELETE FROM users WHERE id IN (SELECT id FROM old_user);    -- 선호 태그·제외 재료·행동 가중치는 CASCADE

-- 인기 재료가 더 자주 쓰이도록 무작위 순위의 Zipf 근사 가중치를 둔다.
-- 표본은 Efraimidis-Spirakis 키 u^(1/w)를 언더플로 없이 로그로 비교한다: ln(u)/w 내림차순.
CREATE TEMP TABLE pool ON COMMIT DROP AS
SELECT id, base_unit, is_pantry_staple,
       1.0 / power(row_number() OVER (ORDER BY random()), 0.8) AS w
FROM ingredient;

CREATE TEMP TABLE tag_by_type ON COMMIT DROP AS
SELECT type, array_agg(id ORDER BY id) AS ids FROM tag GROUP BY type;

-- 2. 사용자. 비밀번호는 모두 dummy1234! (BCrypt cost 10)
WITH inserted AS (
INSERT INTO users (email, password, nickname, created_at, updated_at)
SELECT format('user%s@dummy.example.com', g),
       '$2a$10$pINpRgStge2/ZlEoG2u8yOMCH.DKJkdSPs60bk4vfBWN5VqF..TLy',
       format('더미%s', g), t, t
FROM (SELECT g, (now() AT TIME ZONE 'utc') - random() * interval '400 days' AS t
      FROM generate_series(1, :users) g) s
RETURNING id
)
INSERT INTO load_test_dummy_user SELECT id FROM inserted;

-- 사용자별 좋아요·저장 개수는 소수에 몰리도록 random()^2로 뽑는다(평균 50, 10).
CREATE TEMP TABLE du ON COMMIT DROP AS
SELECT id, row_number() OVER (ORDER BY id) - 1 AS n,
       floor(power(random(), 2) * 150)::int AS like_n,
       floor(power(random(), 2) * 30)::int AS bookmark_n
FROM load_test_dummy_user;

INSERT INTO user_preference_tag (user_id, tag_id, weight, created_at, updated_at)
SELECT u.id, t.id, 1.0, now() AT TIME ZONE 'utc', now() AT TIME ZONE 'utc'
FROM du u CROSS JOIN tag t
WHERE random() < 0.15;

INSERT INTO user_behavior_tag_weight (user_id, tag_id, weight, updated_at)
SELECT u.id, t.id, round((random() * 10)::numeric, 2), (now() AT TIME ZONE 'utc') - random() * interval '30 days'
FROM du u CROSS JOIN tag t
WHERE random() < 0.3;

-- 사용자 10명 중 약 1명이 알레르기 재료 하나를 가진다.
INSERT INTO user_excluded_ingredient (user_id, ingredient_id, type, created_at, updated_at)
SELECT u.id, p.id, CASE WHEN random() < 0.3 THEN 'ALLERGY' ELSE 'DISLIKE' END,
       now() AT TIME ZONE 'utc', now() AT TIME ZONE 'utc'
FROM du u CROSS JOIN pool p
WHERE random() < 0.002;

-- 3. 커뮤니티 레시피. 5%는 최근 7일(둘러보기), 1% 숨김, 2% 삭제.
WITH inserted AS (
INSERT INTO recipe (author_id, source, title, difficulty, cook_time_minutes, servings, like_count, status,
                    created_at, updated_at)
SELECT u.id, 'COMMUNITY',
       format('[더미] %s %s #%s',
              (ARRAY['매콤','달콤','고소한','담백한','새콤한','얼큰한','간단','든든한'])[1 + floor(random() * 8)::int],
              (ARRAY['볶음','찌개','조림','무침','구이','덮밥','파스타','샐러드','전','국'])[1 + floor(random() * 10)::int],
              s.g),
       (ARRAY['EASY','NORMAL','HARD'])[1 + floor(random() * 3)::int],
       5 + floor(random() * 116)::int, 1 + floor(random() * 4)::int, 0,
       CASE WHEN s.r < 0.01 THEN 'HIDDEN' WHEN s.r < 0.03 THEN 'DELETED' ELSE 'PUBLISHED' END,
       s.t, s.t
FROM (SELECT g, floor(random() * :users)::int AS un, random() AS r,
             (now() AT TIME ZONE 'utc') - CASE WHEN random() < 0.05 THEN random() * interval '7 days'
                                               ELSE interval '7 days' + random() * interval '358 days' END AS t
      FROM generate_series(1, :recipes) g) s
JOIN du u ON u.n = s.un
RETURNING id
)
INSERT INTO load_test_dummy_recipe SELECT id FROM inserted;

-- 4. AI 생성 레시피(캐시 히트 시나리오). 재료 집합마다 1~3개, ingredient_set_hash는 IngredientSetHash.of와 같은 방식
--    (중복 제거·정렬한 재료 id를 ','로 이은 문자열의 SHA-256 hex)로 만든다.
CREATE TEMP TABLE ai_set ON COMMIT DROP AS
SELECT DISTINCT ON (hash) s, ids, hash
FROM (SELECT s, ids, encode(sha256(convert_to(array_to_string(ids, ','), 'UTF8')), 'hex') AS hash
      FROM (SELECT s, ARRAY(SELECT id FROM (SELECT id FROM pool
                                            WHERE NOT is_pantry_staple
                                            ORDER BY ln(1 - random()) / w DESC
                                            LIMIT 2 + s % 3) picked
                            ORDER BY id) AS ids
            FROM generate_series(1, :ai_sets) s) x) y
ORDER BY hash, s;

WITH inserted AS (
INSERT INTO recipe (source, ingredient_set_hash, title, difficulty, cook_time_minutes, servings, like_count,
                    status, created_at, updated_at)
SELECT 'AI_GENERATED', x.hash, format('[더미] AI 추천 레시피 %s-%s', x.s, x.k),
       (ARRAY['EASY','NORMAL','HARD'])[1 + floor(random() * 3)::int],
       5 + floor(random() * 56)::int, 1 + floor(random() * 4)::int, 0, 'PUBLISHED', x.t, x.t
FROM (SELECT a.hash, a.s, k, (now() AT TIME ZONE 'utc') - random() * interval '90 days' AS t
      FROM ai_set a CROSS JOIN LATERAL generate_series(1, 1 + a.s % 3) k) x
RETURNING id
)
INSERT INTO load_test_dummy_recipe SELECT id FROM inserted;

-- 더미 레시피 전체. 레시피별 최상위 댓글 수도 random()^2로 뽑는다(평균 2).
CREATE TEMP TABLE dr ON COMMIT DROP AS
SELECT r.id, source, difficulty, ingredient_set_hash, created_at,
       row_number() OVER (ORDER BY r.id) - 1 AS n,
       floor(power(random(), 2) * 6)::int AS comment_n
FROM recipe r JOIN load_test_dummy_recipe d ON d.id = r.id;
CREATE INDEX ON dr (n);
ANALYZE dr;

-- 5. 레시피 재료·단계·태그. 순서 컬럼은 JPA @OrderColumn이라 0부터 시작한다.
INSERT INTO recipe_ingredient (recipe_id, ingredient_order, ingredient_id, quantity, unit)
SELECT r.id, x.ord - 1, x.id,
       CASE x.base_unit WHEN '개' THEN 1 + floor(random() * 3)
                        WHEN 'ml' THEN 10 * (1 + floor(random() * 30))
                        ELSE 10 * (1 + floor(random() * 40)) END,
       x.base_unit
FROM dr r
CROSS JOIN LATERAL (
    SELECT picked.id, picked.base_unit, row_number() OVER () AS ord
    FROM (SELECT p.id, p.base_unit FROM pool p
          ORDER BY ln(1 - random()) / p.w DESC
          LIMIT 3 + r.id % 8) picked
) x
WHERE r.source = 'COMMUNITY';

INSERT INTO recipe_ingredient (recipe_id, ingredient_order, ingredient_id, quantity, unit)
SELECT r.id, i.ord - 1, i.id,
       CASE p.base_unit WHEN '개' THEN 1 + floor(random() * 3) ELSE 10 * (1 + floor(random() * 30)) END,
       p.base_unit
FROM dr r
JOIN ai_set a ON a.hash = r.ingredient_set_hash
CROSS JOIN LATERAL unnest(a.ids) WITH ORDINALITY AS i(id, ord)
JOIN pool p ON p.id = i.id;

INSERT INTO recipe_step (recipe_id, step_order, content)
SELECT r.id, k - 1,
       (ARRAY['재료를 깨끗이 씻어 먹기 좋은 크기로 손질한다.',
              '팬을 달군 뒤 기름을 두르고 향채를 볶는다.',
              '주재료를 넣고 중불에서 익힌다.',
              '양념을 넣고 골고루 섞어 간을 맞춘다.',
              '불을 줄이고 국물이 자작해질 때까지 졸인다.',
              '그릇에 담고 고명을 올려 마무리한다.'])[1 + (k - 1) % 6]
FROM dr r
CROSS JOIN LATERAL generate_series(1, 3 + r.id % 6) k;

-- 음식 종류 1개(대표 태그), 맛·목적은 60% 확률로 1개씩, 난이도 태그는 difficulty와 맞춘다.
INSERT INTO recipe_tag (recipe_id, tag_id)
SELECT r.id, t.ids[1 + floor(random() * cardinality(t.ids))::int]
FROM dr r JOIN tag_by_type t ON t.type = 'CUISINE'
UNION ALL
SELECT r.id, t.ids[1 + floor(random() * cardinality(t.ids))::int]
FROM dr r JOIN tag_by_type t ON t.type IN ('TASTE', 'PURPOSE')
WHERE random() < 0.6
UNION ALL
SELECT r.id, t.ids[array_position(ARRAY['EASY','NORMAL','HARD'], r.difficulty)] -- 초보·중급·고급 순서로 시드됨
FROM dr r JOIN tag_by_type t ON t.type = 'DIFFICULTY';

-- 6. 좋아요·저장. 인기 순위 p를 random()^3으로 뽑아 소수 레시피에 몰리게 하고, 큰 소수를 곱해 순위를 레시피 id와 섞는다.
CREATE TEMP TABLE recipe_n ON COMMIT DROP AS SELECT count(*) AS cnt FROM dr;

INSERT INTO recipe_like (user_id, recipe_id, created_at, updated_at)
SELECT x.user_id, r.id, tt.t, tt.t
FROM (SELECT u.id AS user_id,
             (floor(power(random(), 3) * c.cnt)::bigint * 1000003) % c.cnt AS rn,
             random() AS f
      FROM du u CROSS JOIN recipe_n c CROSS JOIN LATERAL generate_series(1, u.like_n) k) x
JOIN dr r ON r.n = x.rn
CROSS JOIN LATERAL (SELECT r.created_at + x.f * ((now() AT TIME ZONE 'utc') - r.created_at) AS t) tt
ON CONFLICT ON CONSTRAINT uk_recipe_like_user_recipe DO NOTHING;

INSERT INTO recipe_bookmark (user_id, recipe_id, created_at, updated_at)
SELECT x.user_id, r.id, tt.t, tt.t
FROM (SELECT u.id AS user_id,
             (floor(power(random(), 3) * c.cnt)::bigint * 1000003) % c.cnt AS rn,
             random() AS f
      FROM du u CROSS JOIN recipe_n c CROSS JOIN LATERAL generate_series(1, u.bookmark_n) k) x
JOIN dr r ON r.n = x.rn
CROSS JOIN LATERAL (SELECT r.created_at + x.f * ((now() AT TIME ZONE 'utc') - r.created_at) AS t) tt
ON CONFLICT ON CONSTRAINT uk_recipe_bookmark_user_recipe DO NOTHING;

-- 7. 댓글. 최상위 댓글의 25%에 대댓글 1개, 3%는 소프트 삭제.
CREATE TEMP TABLE user_n ON COMMIT DROP AS SELECT count(*) AS cnt FROM du;

INSERT INTO comment (recipe_id, user_id, content, deleted, created_at, updated_at)
SELECT x.recipe_id, u.id, x.content, x.d < 0.03, x.t, x.t
FROM (SELECT r.id AS recipe_id, floor(random() * c.cnt)::int AS un, random() AS d,
             (ARRAY['맛있어요!','따라 해봤는데 간단하네요.','양념 비율이 딱 좋아요.','다음에 또 해볼게요.',
                    '아이들이 잘 먹어요.','조금 짰어요.'])[1 + floor(random() * 6)::int] AS content,
             r.created_at + random() * ((now() AT TIME ZONE 'utc') - r.created_at) AS t
      FROM dr r CROSS JOIN user_n c CROSS JOIN LATERAL generate_series(1, r.comment_n) k) x
JOIN du u ON u.n = x.un;

INSERT INTO comment (recipe_id, user_id, parent_id, content, deleted, created_at, updated_at)
SELECT p.recipe_id, u.id, p.id, '감사합니다!', false, x.t, x.t
FROM comment p
JOIN dr r ON r.id = p.recipe_id
CROSS JOIN user_n c
CROSS JOIN LATERAL (SELECT floor(random() * c.cnt)::int AS un,
                           p.created_at + random() * ((now() AT TIME ZONE 'utc') - p.created_at) AS t,
                           random() AS pick) x
JOIN du u ON u.n = x.un
WHERE p.parent_id IS NULL AND x.pick < 0.25;

-- 8. like_count를 recipe_like 행 수와 맞춘다. 앱의 Redis 증감분(recipe:like:delta)이 남아 있으면 그만큼 어긋나므로 앱을 끄고 실행한다.
INSERT INTO affected_recipe_likes SELECT id FROM dr;
UPDATE recipe r SET like_count = counts.total
FROM (SELECT a.recipe_id, count(l.recipe_id) AS total
      FROM (SELECT DISTINCT recipe_id FROM affected_recipe_likes) a
      LEFT JOIN recipe_like l ON l.recipe_id = a.recipe_id
      GROUP BY a.recipe_id) counts
WHERE counts.recipe_id = r.id AND r.like_count <> counts.total;

-- 9. 자체 검증. 하나라도 어긋나면 예외로 전체를 롤백한다.
DO $$
DECLARE
    bad bigint;
BEGIN
    SELECT count(*) INTO bad FROM recipe r
    WHERE r.id IN (SELECT recipe_id FROM affected_recipe_likes)
      AND r.like_count <> (SELECT count(*) FROM recipe_like l WHERE l.recipe_id = r.id);
    IF bad > 0 THEN RAISE EXCEPTION 'like_count 불일치 레시피 %건', bad; END IF;

    SELECT count(*) INTO bad FROM recipe r
    WHERE r.id IN (SELECT id FROM load_test_dummy_recipe)
      AND (NOT EXISTS (SELECT 1 FROM recipe_ingredient i WHERE i.recipe_id = r.id)
           OR NOT EXISTS (SELECT 1 FROM recipe_step s WHERE s.recipe_id = r.id)
           OR NOT EXISTS (SELECT 1 FROM recipe_tag t WHERE t.recipe_id = r.id));
    IF bad > 0 THEN RAISE EXCEPTION '재료·단계·태그가 빠진 더미 레시피 %건', bad; END IF;

    -- @OrderColumn은 0..n-1이 빈틈없이 있어야 목록에 null이 끼지 않는다.
    SELECT count(*) INTO bad FROM (
        SELECT recipe_id FROM recipe_ingredient GROUP BY recipe_id
        HAVING min(ingredient_order) <> 0 OR max(ingredient_order) <> count(*) - 1
        UNION ALL
        SELECT recipe_id FROM recipe_step GROUP BY recipe_id
        HAVING min(step_order) <> 0 OR max(step_order) <> count(*) - 1) g;
    IF bad > 0 THEN RAISE EXCEPTION '재료·단계 순서가 0부터 이어지지 않는 레시피 %건', bad; END IF;

    SELECT count(*) INTO bad FROM recipe r
    WHERE r.id IN (SELECT id FROM load_test_dummy_recipe) AND r.source = 'AI_GENERATED'
      AND r.ingredient_set_hash <> (SELECT encode(sha256(convert_to(string_agg(i.ingredient_id::text, ',' ORDER BY i.ingredient_id), 'UTF8')), 'hex')
                                    FROM recipe_ingredient i WHERE i.recipe_id = r.id);
    IF bad > 0 THEN RAISE EXCEPTION 'ingredient_set_hash가 재료와 맞지 않는 AI 레시피 %건', bad; END IF;

    SELECT count(*) INTO bad FROM comment c JOIN comment p ON p.id = c.parent_id
    WHERE p.parent_id IS NOT NULL OR p.recipe_id <> c.recipe_id;
    IF bad > 0 THEN RAISE EXCEPTION '대댓글 규칙(1단계, 같은 레시피) 위반 %건', bad; END IF;
END $$;

COMMIT;
ANALYZE;

-- 10. 결과 요약
SELECT 'users' AS what, count(*) AS cnt FROM load_test_dummy_user
UNION ALL SELECT 'recipe(COMMUNITY)', count(*) FROM recipe WHERE id IN (SELECT id FROM load_test_dummy_recipe) AND source = 'COMMUNITY'
UNION ALL SELECT 'recipe(AI_GENERATED)', count(*) FROM recipe WHERE id IN (SELECT id FROM load_test_dummy_recipe) AND source = 'AI_GENERATED'
UNION ALL SELECT 'recipe(최근 7일 PUBLISHED)', count(*) FROM recipe
          WHERE id IN (SELECT id FROM load_test_dummy_recipe) AND status = 'PUBLISHED'
            AND created_at >= (now() AT TIME ZONE 'utc') - interval '7 days'
UNION ALL SELECT 'ai ingredient_set_hash', count(DISTINCT ingredient_set_hash) FROM recipe WHERE id IN (SELECT id FROM load_test_dummy_recipe)
UNION ALL SELECT 'recipe_ingredient', count(*) FROM recipe_ingredient
UNION ALL SELECT 'recipe_step', count(*) FROM recipe_step
UNION ALL SELECT 'recipe_tag', count(*) FROM recipe_tag
UNION ALL SELECT 'recipe_like', count(*) FROM recipe_like
UNION ALL SELECT 'recipe_bookmark', count(*) FROM recipe_bookmark
UNION ALL SELECT 'comment', count(*) FROM comment
UNION ALL SELECT 'user_preference_tag', count(*) FROM user_preference_tag
UNION ALL SELECT 'user_behavior_tag_weight', count(*) FROM user_behavior_tag_weight
UNION ALL SELECT 'user_excluded_ingredient', count(*) FROM user_excluded_ingredient;
