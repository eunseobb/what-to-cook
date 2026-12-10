# 부하 테스트용 더미 데이터 (F7-2)

`scripts/load-test/dummy-data.sql`이 사용자 1만 명, 레시피 10만 건 이상과 좋아요·저장·댓글·취향 데이터를 만든다.
앱 기동 시 자동으로 들어가지 않으며 직접 실행해야 한다.

## 실행

```bash
docker compose up -d
cd backend && ./gradlew bootRun   # 처음 한 번: Flyway 마이그레이션과 재료 마스터 시드 적재. 적재 후 앱을 끈다
cd ..
PGPASSWORD=whattocook psql -h localhost -p 5432 -U whattocook -d whattocook \
  -v ON_ERROR_STOP=1 -f scripts/load-test/dummy-data.sql
```

- 규모 조절: `-v users=10000 -v recipes=100000 -v ai_sets=2000` (기본값)
- 다시 실행하면 이전 더미 데이터를 지우고 같은 시드(`setseed`)로 다시 만든다. 실제 사용자·시드 레시피는 건드리지 않는다.
  - 스크립트가 생성한 사용자·레시피 ID를 추적 테이블에 기록한다. 추적된 더미 사용자의 테스트 활동도 함께 정리한다.
  - 이전 버전으로 만든 데이터는 생성 ID 기록이 없다. 그 데이터가 있는 환경에서는 새 테스트 DB를 사용한다. 이메일이나 제목만 보고 기존 행을 삭제하지 않는다.
- 한 트랜잭션으로 돈다. 끝의 자체 검증(like_count 일치, 재료·단계·태그 존재, 순서 컬럼 0부터 연속, AI 해시 일치, 대댓글 1단계)이 실패하면 전체를 롤백한다.
- `recipe.like_count`를 `recipe_like` 행 수로 다시 맞추므로 앱을 끄고 실행한다. 앱이 켜져 있으면 Redis의 반영 전 증감분(`recipe:like:delta`)만큼 어긋날 수 있다.
- 마지막에 표 이름별 건수를 출력한다(더미 외 시드 레시피의 행도 포함).

## 로그인 (k6)

| 항목 | 값 |
|---|---|
| 이메일 | `user{1..users}@dummy.example.com` (예: `user42@dummy.example.com`) |
| 비밀번호 | `dummy1234!` (모두 같음, BCrypt cost 10) |

`POST /api/auth/login` `{"email":"user42@dummy.example.com","password":"dummy1234!"}` → `accessToken`.
BCrypt 검증 비용이 커서 로그인은 VU마다 `setup`에서 한 번만 하고 토큰을 재사용한다.

## 데이터 모양 (시나리오별)

| 시나리오 | 데이터 |
|---|---|
| ① 재료 기반 검색 | 커뮤니티 레시피마다 재료 3~10개. 재료는 Zipf 근사 가중치로 뽑아 인기 재료(무작위로 정한 순위)에 쏠린다. 기본 양념 포함 |
| ② 상세 조회 | 단계 3~8개, 태그(음식 종류 1 + 맛·목적 각 60% + 난이도 1), 댓글 평균 2개 + 대댓글 25% |
| ③ 좋아요 동시 요청 | 사용자별 좋아요 평균 약 50개(random()^2), 레시피 쪽은 소수에 몰림(random()^3). 좋아요 없는 레시피에 새로 누르면 된다 |
| ④ 인기 목록·둘러보기 | `like_count`가 `recipe_like`와 일치. 커뮤니티 레시피의 5%가 최근 7일 안에 작성됨. 1% 숨김, 2% 삭제 |
| ⑤ AI 캐시 히트·미스 | `ai_sets`개 재료 집합(2~4개, 중복 제외)마다 AI 레시피 1~3개. `ingredient_set_hash`는 `IngredientSetHash.of`와 같은 방식 |
| 취향·필터 | 사용자별 선호 태그(태그마다 15%), 행동 가중치(30%), 제외 재료(약 10명 중 1명이 알레르기 1개) |

### AI 캐시 히트용 재료 집합 뽑기

```sql
-- 요청 본문 {"ingredients": [...]}에 그대로 넣는다. 이 집합이 아닌 조합은 캐시 미스(LLM 호출)다.
SELECT r.ingredient_set_hash, json_agg(DISTINCT i.name) AS ingredients
FROM recipe r
JOIN recipe_ingredient ri ON ri.recipe_id = r.id
JOIN ingredient i ON i.id = ri.ingredient_id
JOIN load_test_dummy_recipe d ON d.id = r.id
WHERE r.source = 'AI_GENERATED'
GROUP BY r.ingredient_set_hash;
```

## 측정 (로컬, Apple Silicon Mac, Docker postgres:16-alpine, 기본 규모)

| 항목 | 값 |
|---|---|
| 빈 DB에서 생성 | 약 45초 |
| 재실행(이전 더미 삭제 포함) | 약 54초 |

| 표 | 건수 |
|---|---|
| users (더미) | 10,000 |
| recipe (COMMUNITY / AI_GENERATED) | 100,000 / 3,842 |
| recipe (최근 7일, PUBLISHED) | 5,242 |
| AI 재료 집합(`ingredient_set_hash`) | 1,857 |
| recipe_ingredient | 665,827 |
| recipe_step | 572,542 |
| recipe_tag | 334,284 |
| recipe_like | 484,607 |
| recipe_bookmark | 94,891 |
| comment | 205,581 |
| user_preference_tag / user_behavior_tag_weight / user_excluded_ingredient | 28,197 / 56,715 / 3,416 |

(recipe_* 건수에는 시드 레시피 338건의 행이 포함된다.)
