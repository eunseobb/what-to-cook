# 부하 테스트 1회차 (F7-3, Before)

애플리케이션 코드를 바꾸지 않은 현재 상태의 기준선이다. 여기서 찾은 병목은 F7-1(캐싱), F7-4(부하 테스트 2회차)에서 개선하고 같은 방법으로 다시 잰다.
모든 수치는 아래 환경에서 2026-12-10에 직접 측정한 값이다.

## 요약

| 시나리오 | VU | 요청 수 | TPS | p95 (ms) | p99 (ms) | 에러율 |
|---|---|---|---|---|---|---|
| ① 재료 기반 검색 `POST /api/recommendations` | 50 | 318 | **4.5** | **40,182** | **54,107** | **14.47%** |
| ② 상세 조회 `GET /api/recipes/{id}` | 50 | 223,604 | 3,194 | 23.7 | 30.5 | 0% |
| ③ 좋아요 동시 요청 (redis 전략, 기본) | 50 | 266,406 | 3,806 | 21.6 | 31.2 | 0% |
| ③' 좋아요 동시 요청 (lock 전략, 비교) | 50 | 161,516 | 2,307 | 34.9 | 50.8 | 0% |
| ④ 인기 목록 `GET /api/recipes?sort=POPULAR[&days=7]` | 50 | 247,503 | 3,536 | 23.4 | 32.1 | 0% |
| ⑤ AI 캐시 히트 `POST /api/recommendations/ai` | 50 | 132,235 | 1,889 | 42.7 | 69.6 | 0% |
| ⑤ AI 캐시 미스 (스텁 3초) | 20 | 생성 108건 | 생성 1.2건/s | 완료까지 15,223 | 완료까지 15,648 | 0% |

- TPS = 시나리오 요청 수 ÷ 70초(램프업 10초 + 유지 60초). setup의 로그인 요청은 뺐다.
- 좋아요는 좋아요 + 취소 요청을 합친 수다.
- AI 캐시 미스의 p95·p99는 요청부터 폴링으로 결과(COMPLETED)를 받기까지의 시간이다. 요청 API 자체는 p95 13.4ms, 폴링 API는 p95 10.1ms.

| 시나리오 | Hikari active 평균 / 최대 (풀 10) | Hikari 대기 최대 | pg active 최대 | 앱 CPU 평균 | DB CPU 평균 / 최대 | Redis 읽기 hits / misses |
|---|---|---|---|---|---|---|
| ① 재료 검색 | 9.4 / 10 | 40 | 10 | 26% | **787% / 880%** | 0 / 22 |
| ② 상세 조회 | 9.5 / 10 | 40 | 3 | 127% | 199% / 221% | 0 / 12 |
| ③ 좋아요 (redis) | 9.8 / 10 | 42 | 9 | 142% | 158% / 174% | 14 / 7 |
| ③' 좋아요 (lock) | 9.6 / 10 | 42 | 10 | 123% | 139% / 161% | 0 / 0 |
| ④ 인기 목록 | 9.3 / 10 | 40 | 5 | 169% | 347% / 398% | 0 / 14 |
| ⑤ AI 히트 | 9.0 / 10 | 40 | 4 | 183% | 198% / 259% | 0 / 14 |
| ⑤ AI 미스 (20 VU) | 0.3 / 6 | 0 | 0 | 39% | 2% / 4% | 2,829 / 18 |

CPU는 코어 1개 = 100%다(8코어). Redis hits/misses는 `INFO stats`의 keyspace_hits/misses 구간 차이다(읽기 명령만 센다).

## 리뷰 반영 후 리소스 재측정 (2026-12-10)

동일한 데이터 규모(사용자 1만 명, 커뮤니티 레시피 10만 건, AI 레시피 3,842건), k6 v0.57.0, 10초 램프업과 60초 유지 조건에서 7개 시나리오를 재실행했다. AI 미스는 VU 20명과 3초 OpenAI 스텁을 사용했다. 위 표와 시나리오별 관찰은 최초 실행 기록이다. 준비 로그인 구간이 섞인 최초 리소스 수치와 구간을 제한한 아래 수치 사이의 차이는 성능 개선량으로 해석할 수 없다.

| 시나리오 | 샘플 | Hikari active 평균 / 최대 | Hikari 대기 최대 | pg active 최대 | 앱 CPU 평균 | DB CPU 평균 / 최대 | Redis hits / misses |
|---|---:|---:|---:|---:|---:|---:|---:|
| 재료 검색 | 34 | 10.0 / 10 | 41 | 10 | 11% | 823% / 907% | 0 / 18 |
| 상세 조회 | 25 | 10.0 / 10 | 40 | 2 | 96% | 125% / 145% | 0 / 12 |
| 좋아요 (Redis) | 25 | 10.0 / 10 | 42 | 7 | 117% | 122% / 137% | 14 / 7 |
| 좋아요 (비관적 락) | 25 | 10.0 / 10 | 42 | 8 | 107% | 96% / 112% | 0 / 0 |
| 인기 목록 | 25 | 9.7 / 10 | 40 | 4 | 157% | 230% / 265% | 0 / 14 |
| AI 캐시 히트 | 24 | 10.0 / 10 | 40 | 4 | 125% | 202% / 512% | 0 / 14 |
| AI 캐시 미스 (20 VU) | 30 | 0.1 / 1 | 0 | 0 | 14% | 1% / 3% | 2821 / 16 |

AI 미스의 202 접수는 108건, 종료 상태 확인은 108건(COMPLETED 108건), 미완료는 0건이었다. 별도 검증에서 결과가 35초 뒤 도착하는 작업은 종료 유예 중 완료로 집계됐고, 일부러 종료 유예를 1초로 줄인 경우 미완료 1건으로 집계됐다.

## 신규 부하 투입 구간으로 제한한 리소스 기준선 (2026-12-10)

앞선 재측정은 `teardown()`까지 포함했다. 아래는 신규 반복을 시작하는 70초(램프업 10초 + 유지 60초)에 완전히 포함된 샘플만 집계한 7개 시나리오 결과다. 이전 표는 당시 집계 범위의 기록이다. 집계 구간이 바뀌었으므로 두 표의 차이를 애플리케이션 성능 개선량으로 해석하지 않는다.

동일한 Apple M3, 일회용 PostgreSQL 16·Redis 7, JVM 17, k6 v0.57.0 환경에서 재실행했다. 사용자 1만 명, 커뮤니티 레시피 10만 건, AI 레시피 3,842건을 사용했다. AI 미스는 20 VU와 3초 OpenAI 스텁, 나머지는 50 VU를 사용했다.

| 시나리오 | 샘플 | Hikari active 평균 / 최대 | Hikari 대기 최대 | pg active 최대 | 앱 CPU 평균 | DB CPU 평균 / 최대 | Redis hits / misses |
|---|---:|---:|---:|---:|---:|---:|---:|
| 재료 검색 | 23 | 10.0 / 10 | 40 | 10 | 15% | 825% / 843% | 0 / 14 |
| 상세 조회 | 25 | 10.0 / 10 | 40 | 4 | 92% | 124% / 149% | 0 / 14 |
| 좋아요 (Redis) | 25 | 10.0 / 10 | 42 | 5 | 115% | 124% / 134% | 12 / 6 |
| 좋아요 (비관적 락) | 25 | 9.9 / 10 | 42 | 9 | 104% | 95% / 105% | 0 / 0 |
| 인기 목록 | 24 | 9.9 / 10 | 40 | 5 | 156% | 230% / 296% | 0 / 12 |
| AI 캐시 히트 | 25 | 10.0 / 10 | 40 | 3 | 137% | 169% / 230% | 0 / 14 |
| AI 캐시 미스 (20 VU) | 25 | 0.0 / 1 | 0 | 0 | 14% | 1% / 3% | 2396 / 14 |

AI 미스에서 202 접수 108건, 종료 상태 확인 108건(COMPLETED 108건), 종료 상태 미확인 0건을 기록했다.

7개 실행마다 기록된 집계 범위가 70,000ms인지 확인하고 원본 CSV에서 선택된 샘플 수와 Redis 누적값의 차이를 대조했다. 경계 검증에서는 준비 구간, 종료 경계를 넘는 샘플과 종료 유예 샘플이 제외됐다. 별도 AI 검증에서 `DURATION=1s500ms`로 설정하자 11,500ms에 부하 투입 구간이 끝났고, 35초 뒤 도착한 작업은 131초 종료 유예 안에서 완료로 집계됐다.

## 환경

| 항목 | 값 |
|---|---|
| 장비 | MacBook (Apple M3, 8코어, RAM 16GB), macOS 15.7.3 |
| Docker | Docker Desktop 28.0.1, VM에 CPU 8개, 메모리 7.65GiB |
| DB | `postgres:16-alpine` 기본 설정(shared_buffers 128MB, work_mem 4MB), 일회용 컨테이너(포트 15432, 볼륨 없음) |
| Redis | `redis:7-alpine` 기본 설정, 일회용 컨테이너(포트 16379) |
| 앱 | 호스트에서 `java -jar` (OpenJDK 17.0.14, `-Xms1g -Xmx1g`), local 프로파일, Tomcat·Hikari 기본값(스레드 200, 커넥션 풀 10), SQL 로그 끔 |
| OpenAI | `scripts/load-test/openai-stub.py`, 응답 지연 **3,000ms** (실제 API 호출 없음) |
| 부하 생성 | k6 v0.57.0, 같은 장비에서 실행(앱·DB와 CPU를 나눠 씀). ramping-vus: 10초 동안 1→VU, 60초 유지, 요청 사이 대기 없음(닫힌 모델) |
| 데이터 | F7-2 `dummy-data.sql` 기본 규모(사용자 1만, 레시피 10만 3,842, 좋아요 48만 등, [dummy-data.md](dummy-data.md)) |
| 코드 | `feature/global-dummy-data` 기준(커밋 `ffc1250`), 애플리케이션 코드 변경 없음 |

## 실행 방법

```bash
# 1. 일회용 DB·Redis (실제 로컬 볼륨 what-to-cook_postgres-data는 쓰지 않는다)
docker run -d --name wtc-lt-postgres -e POSTGRES_DB=whattocook -e POSTGRES_USER=whattocook \
  -e POSTGRES_PASSWORD=whattocook -e TZ=Asia/Seoul -p 15432:5432 postgres:16-alpine
docker run -d --name wtc-lt-redis -p 16379:6379 redis:7-alpine

# 2. OpenAI 스텁과 앱 (앱을 한 번 띄워 Flyway·재료 시드를 적재한 뒤 끈다)
python3 scripts/load-test/openai-stub.py --delay-ms 3000 &
(cd backend && ./gradlew bootJar)
scripts/load-test/run-app.sh    # 기동 확인 후 종료

# 3. 더미 데이터와 k6 입력 데이터
export PGPASSWORD=whattocook
psql -h localhost -p 15432 -U whattocook -d whattocook -v ON_ERROR_STOP=1 -f scripts/load-test/dummy-data.sql
(cd scripts/load-test/k6 && mkdir -p data && psql -h localhost -p 15432 -U whattocook -d whattocook -v ON_ERROR_STOP=1 -f prepare-data.sql)

# 4. 앱을 다시 띄우고 시나리오 실행 (결과: scripts/load-test/results/<라벨>.{txt,json,csv})
scripts/load-test/run-app.sh &
scripts/load-test/run-scenario.sh popular
scripts/load-test/run-scenario.sh detail
scripts/load-test/run-scenario.sh search
scripts/load-test/run-scenario.sh ai ai-hit -e MODE=hit
scripts/load-test/run-scenario.sh ai ai-miss -e MODE=miss -e VUS=20 -e USER_FROM=1001
scripts/load-test/run-scenario.sh like like-redis
APP_LIKE_STRATEGY=lock scripts/load-test/run-app.sh &   # 앱을 다시 띄운 뒤
scripts/load-test/run-scenario.sh like like-lock

# 5. 정리
docker rm -f -v wtc-lt-postgres wtc-lt-redis
```

- 옵션: `-e VUS=50 -e DURATION=60s`(기본값), `-e USERS=`(로그인할 사용자 수), `-e USER_FROM=`(사용자 번호 시작). k6 경로는 `K6` 환경변수.
- AI 미스는 사용자별 생성 한도(시간당 10회)를 쓰므로, 다시 돌릴 때는 `USER_FROM`을 바꾸거나 Redis를 비운다.
- 지표 샘플링(`sample-metrics.sh`) 간격은 약 2~3초다(`docker stats`가 1초 넘게 걸린다).
- 리소스 요약은 k6가 기록한 `main` 시작부터 설정된 단계 시간의 합이 끝나는 시각까지 완전히 포함된 샘플만 사용한다. 집계 시작·종료 시각(Unix 밀리초)은 `*-metrics.txt`에 남긴다. 원본 CSV에는 준비 구간과 샘플 시작·종료 시각도 남는다. Redis 카운터는 선택된 첫 샘플과 마지막 샘플의 차이다.
- AI는 폴링에 최대 120초를 쓰고, 개별 요청은 최대 10초로 제한한다. 종료 유예는 마지막 POST와 폴링을 고려해 131초로 설정한다. `ai_jobs`의 `accepted`는 202 응답, `settled`는 COMPLETED·FAILED 확인, `incomplete`는 그 차이다. 폴링 타임아웃과 관측 실패는 완료 상태로 세지 않는다.

### 시나리오 내용

| 시나리오 | 요청 |
|---|---|
| ① 재료 검색 | 로그인 사용자 200명 토큰 중 무작위, 많이 쓰이는 재료 상위 60개 중 3~5개, 첫 페이지(20건) |
| ② 상세 조회 | 비로그인, 공개 커뮤니티 레시피 5,000개 중 무작위 |
| ③ 좋아요 | VU마다 다른 사용자(50명)가 같은 레시피 5개에 좋아요 → 취소 반복. 이미 좋아요했으면 409가 정상 |
| ④ 인기 목록 | 비로그인, 전체 기간 / 최근 7일 반씩, 30%는 nextCursor로 2페이지까지 |
| ⑤ AI 히트 | 저장된 AI 레시피의 재료 집합(1,857개) 중 무작위 → 200 COMPLETED |
| ⑤ AI 미스 | 재료 3~4개 무작위 조합 → 202 후 0.5초마다 폴링 |

## 시나리오별 관찰

### ① 재료 기반 검색: 가장 큰 병목

- 50 VU에서 70초 동안 318건만 처리했다. 실패 46건(14.47%)은 Hikari 커넥션 대기 30초 초과(`Connection is not available, request timed out after 30003ms`, 앱 로그 132건)로 난 500과 k6 요청 타임아웃(60초)이다.
- DB CPU가 평균 787%(8코어 거의 전부)였고 앱 CPU는 26%였다. 시간은 DB에서 쓴다.
- 부하 없이 한 번 호출해도 0.55초 걸린다(재료 버터·김치·아보카도·차돌박이, 요청당 SQL 8개).
- `findMatchCandidates`의 `EXPLAIN (ANALYZE, BUFFERS)` (같은 재료 4개, 부하 없음):
  - 보유 재료가 들어간 후보 레시피가 **80,716건**(커뮤니티 레시피의 약 80%), 집계 입력 행이 **544,194행**이다.
  - `HashAggregate`가 work_mem(4MB)을 넘어 **디스크로 흘렀다**(Batches 5, Disk Usage 6,968kB).
  - shared buffer hit 667,853, 실행 시간 547.8ms. `limit 200`은 전체를 집계·정렬한 뒤에 걸려서 후보군 사전 축소가 효과가 없다.
- 더미 데이터의 재료 분포가 Zipf에 가까워(버터 52,714행, 김치 35,075행) 인기 재료 조합은 거의 전체 레시피를 훑는다. 실제 분포보다 쏠렸을 수 있지만, 인기 재료로 검색하는 것은 흔한 사용 패턴이다.

### ② 상세 조회

- 3,194 TPS, p95 23.7ms, 에러 없음. 요청당 SQL 6개(부하 없이 SQL 로그로 셈).
- Hikari 풀 10개가 계속 다 쓰였고 대기 요청이 최대 40개였다(VU 50 − 풀 10). DB CPU는 약 2코어로 여유가 있어 풀 크기가 대기열 역할을 한다.
- Redis 읽기가 0이다: 상세 캐시가 아직 없다.

### ③ 좋아요 동시 요청

- 기본 redis 전략: 3,806 TPS, p95 21.6ms. lock(비관적 락) 전략: 2,307 TPS, p95 34.9ms. 같은 조건에서 redis 쪽이 처리량 약 1.65배, p95 약 0.62배였다. 두 전략 모두 에러 없음.
- 끝난 뒤 10초 이상 기다려(카운트 반영 주기 10초) 대상 레시피 5개의 `recipe.like_count`와 `recipe_like` 행 수를 비교했고, 두 전략 모두 5개 전부 일치했다.

```sql
SELECT r.id, r.like_count, (SELECT count(*) FROM recipe_like l WHERE l.recipe_id = r.id) AS actual
FROM recipe r WHERE r.id IN (/* recipe-ids.json 앞 5개 */);
```

- redis 전략도 Hikari 풀이 다 찼다(active 평균 9.8). 좋아요 행 insert/delete는 여전히 DB에서 한다.
- 이번 비교는 1회 측정이다. F7-4에서 반복 측정과 핫 레시피 수(`-e HOT=1`) 변화를 함께 본다.

### ④ 인기 목록

- 3,536 TPS, p95 23.4ms. 전체 기간과 최근 7일, 1페이지와 2페이지 사이 차이는 거의 없었다(p95 23.0~23.8ms). 요청당 SQL 2개.
- 그래도 DB CPU가 평균 347%로 시나리오 중 두 번째로 높았다. 모든 사용자가 같은 첫 페이지를 받는데 매번 DB에서 정렬·조회한다. Redis 읽기 0.

### ⑤ AI 추천

- 캐시 히트(저장된 AI 레시피 재사용): 1,889 TPS, p95 42.7ms, 모두 200 COMPLETED. 앱 단 재사용률은 100%(재료 집합을 히트 목록에서만 골랐다). DB에서 해시로 찾고 레시피 상세를 만든다.
- 캐시 미스(20 VU, 스텁 3초): 생성 108건, 모두 COMPLETED, 완료까지 평균 13.3초, p95 15.2초. LLM 전용 스레드가 4개라 동시에 4건만 생성하고 나머지는 큐에서 기다린다(20 ÷ 4 × 3초 = 15초와 맞는다). 생성 처리량 상한은 약 4 ÷ 3초 = 1.33건/s다.
  - 이때 웹 요청 API(POST p95 13.4ms, 폴링 p95 10.1ms)와 DB(CPU 2%)는 한가했다: LLM 호출 격리는 의도대로 동작했다.
  - Redis hits 2,829는 폴링이 작업 상태를 읽은 것이다.
- 과부하 확인(80 VU, 참고용, 사용자 1,000명): 큐(50)가 차서 `429 C007` 9,926건이 났고, 거절된 VU가 쉬지 않고 다시 요청해 사용자별 생성 한도(시간당 10회)를 다 써 `429 AI006` 162,726건이 이어졌다. 완료 74건, 완료까지 p95 42.3초. 큐에서 기다린 시간은 Resilience4j TimeLimiter(30초) 밖이라 30초를 넘겼다. 무작위 조합이 앞서 생성된 집합과 겹쳐 재사용된 경우가 85건 있었다.

## 병목 후보 (F7-1, F7-4 대상)

근거는 위 측정값이다. 개선 효과는 2회차에서 같은 스크립트로 Before/After를 비교한다.

1. **재료 매칭 쿼리** (① 근거: 4.5 TPS, DB CPU 787%, 후보 80,716건·집계 54만 행, HashAggregate 디스크 사용)
   - 후보군을 집계 전에 줄인다(예: 레시피별 필요 재료 수를 비정규화해 두고, 보유 재료 수 기준 상위만 먼저 고르기).
   - 집계 메모리(work_mem) 또는 집계 방식 조정, 인덱스·조인 순서 재검토.
   - 같은 재료 집합의 결과 캐싱(정규화된 재료 해시 키).
2. **커넥션 풀 크기** (②~⑤ 근거: 모든 DB 시나리오에서 Hikari 10개가 다 차고 대기 40개, 이때 DB CPU는 2~3.5코어) — 풀 크기와 Tomcat 스레드 수를 DB 코어 수에 맞춰 조정하고 다시 잰다. ①처럼 DB CPU가 이미 꽉 찬 경우에는 풀을 늘려도 효과가 없을 것이다.
3. **인기 목록·상세 캐싱** (②④ 근거: Redis 읽기 0, 인기 목록인데 DB CPU 347%) — 인기 목록 첫 페이지와 레시피 상세(요청당 SQL 6개)를 Redis에 캐싱(F7-1).
4. **AI 생성 대기열** (⑤ 근거: 스레드 4개·큐 50에서 대기 포함 p95 42초, TimeLimiter 30초 밖)
   - 큐에서 기다리는 시간도 제한하거나 큐 크기를 (스레드 수 × 허용 대기 ÷ LLM 지연)에 맞춘다.
   - 429에 `Retry-After`를 주어 클라이언트가 바로 재시도하지 않게 한다. 지금은 큐가 차면 재시도가 사용자 생성 한도를 소모한다.
   - 같은 재료 집합의 동시 생성 합치기(코드의 shortcut 주석과 같은 항목).
5. **좋아요** — redis 전략이 lock보다 처리량 1.65배였지만 여전히 DB 풀을 다 쓴다. 행 insert/delete를 비동기·배치로 바꿀지 2회차에서 판단한다.

## F7-1 캐싱 반영 (After 측정 필요)

병목 후보 3번(인기 목록·상세 캐싱)을 F7-1에서 반영했다. 같은 스크립트(`run-scenario.sh popular`, `detail`)로 After를 아직 재지 않았다. **측정 필요** (F7-4 2회차에서 위 표와 같은 조건으로 잰다).

| 대상 | 캐시 키 | 무효화 |
|---|---|---|
| 상세 `GET /api/recipes/{id}` | `recipe:detail:{id}` (TTL 10분) | 수정·삭제·신고 숨김·좋아요 수 DB 반영(flush)·demo 초기화 시 커밋 뒤 삭제. TTL은 삭제 실패 대비 상한 |
| 인기 목록 첫 페이지 `GET /api/recipes?sort=POPULAR` | `recipe:popular:tags=…:days=…:source=…:size=…` (TTL 1분) | 지우지 않고 TTL로만 갱신. 비로그인·알레르기 없는 사용자만 함께 쓰고, 커서 페이지는 캐시하지 않는다 |

- 인기도는 기존 좋아요 카운트 반영 배치(`RedisRecipeLikeService.flushLikeCounts`, 10초)가 집계하는 `like_count`를 그대로 쓴다.
- 재측정 때 볼 것: ②④의 TPS·p95, DB CPU, Redis hits/misses(1회차는 0 / 12~14). 상세 캐시 히트도 조회 취향 신호 때문에 읽기 전용 트랜잭션(커넥션 대여)은 남아 있어, Hikari active는 크게 줄지 않을 수 있다.

## 한계

- k6·앱·DB가 한 장비에서 CPU를 나눠 쓴다. 절대값보다 시나리오 사이 비교와 회차 사이 Before/After 비교에 쓴다.
- 각 시나리오는 1회씩 70초 측정했다. 편차는 재지 않았다.
- AI 미스 결과는 스텁 지연(3초)에 따라 달라진다. 실제 OpenAI 지연과 실패율은 반영하지 않았다.
- 인기 목록·상세는 비로그인 요청만 쟀다(로그인 시 알레르기 필터가 추가된다).
