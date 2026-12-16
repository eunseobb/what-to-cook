-- 레시피 난이도 태그를 difficulty 컬럼에 한 번 맞춘다(F5-14). 이후 저장은 TagService.withDifficultyTag가 맞춘다.
-- 대응: EASY → 초보, NORMAL → 중급, HARD → 고급 (V3 태그 시드, Difficulty.tagName과 같아야 한다)
DELETE
FROM recipe_tag rt
    USING tag t
WHERE rt.tag_id = t.id
  AND t.type = 'DIFFICULTY';

INSERT INTO recipe_tag (recipe_id, tag_id)
SELECT r.id, t.id
FROM recipe r
         JOIN tag t ON t.type = 'DIFFICULTY'
    AND t.name = CASE r.difficulty
                     WHEN 'EASY' THEN '초보'
                     WHEN 'NORMAL' THEN '중급'
                     WHEN 'HARD' THEN '고급'
        END;
