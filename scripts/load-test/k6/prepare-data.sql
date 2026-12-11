-- k6 시나리오 입력 데이터를 DB에서 뽑아 scripts/load-test/k6/data/*.json으로 쓴다. dummy-data.sql 다음에 한 번 실행한다.
-- 실행: cd scripts/load-test/k6 && mkdir -p data && psql ... -f prepare-data.sql
\pset tuples_only on
\pset format unaligned

-- ① 재료 검색: 커뮤니티 레시피에 많이 쓰인 기본 양념 아닌 재료 60개
\o data/ingredients.json
SELECT json_agg(name) FROM (
    SELECT i.name FROM recipe_ingredient ri JOIN ingredient i ON i.id = ri.ingredient_id
    WHERE NOT i.is_pantry_staple GROUP BY i.name ORDER BY count(*) DESC LIMIT 60) t;

-- ② 상세 조회·③ 좋아요: 공개된 커뮤니티 레시피 id 5,000개 (무작위, 고정 시드)
\o /dev/null
SELECT setseed(0.42);
\o data/recipe-ids.json
SELECT json_agg(id) FROM (
    SELECT id FROM recipe WHERE source = 'COMMUNITY' AND status = 'PUBLISHED' ORDER BY random() LIMIT 5000) t;

-- ⑤ AI 캐시 히트: 저장된 AI 레시피의 재료 집합 (docs/performance/dummy-data.md)
\o data/ai-hit-sets.json
SELECT json_agg(ingredients) FROM (
    SELECT json_agg(DISTINCT i.name) AS ingredients
    FROM recipe r JOIN recipe_ingredient ri ON ri.recipe_id = r.id JOIN ingredient i ON i.id = ri.ingredient_id
    WHERE r.title LIKE '[더미] AI%' GROUP BY r.ingredient_set_hash) t;

-- ⑤ AI 캐시 미스: 기본 양념 아닌 전체 재료 이름 (k6가 무작위 조합을 만든다)
\o data/all-ingredients.json
SELECT json_agg(name ORDER BY id) FROM ingredient WHERE NOT is_pantry_staple;
\o
