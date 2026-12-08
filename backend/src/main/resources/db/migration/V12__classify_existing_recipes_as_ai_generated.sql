-- 작성자도 재료 해시도 없는 레시피는 시드다. 사용자 업로드(작성자 있음)와 LLM 생성(해시 있음)은 그대로 둔다.
UPDATE recipe
SET source = 'AI_GENERATED'
WHERE author_id IS NULL
  AND ingredient_set_hash IS NULL;
