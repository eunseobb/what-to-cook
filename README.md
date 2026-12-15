# what-to-cook

가진 재료로 만들 수 있는 레시피를 추천하는 서비스 (가칭: 냉장고 레시피)

## 구조

```
.
├── backend/              # Spring Boot REST API (Java 17, Gradle)
├── frontend/             # React (Vite + TypeScript), 반응형 + PWA
├── docker-compose.yml    # 로컬 개발용 PostgreSQL, Redis, S3 (+ app 프로파일: 백엔드·프론트)
└── .env.example          # 로컬 환경변수 예시
```

## 컨테이너로 한번에 실행

**필요한 것**: Docker

```bash
docker compose --profile app up -d --build
```

- 프론트 http://localhost:5173, 백엔드 http://localhost:8080 (`local` 프로파일). 8080·5173을 쓰는 `bootRun`·`npm run dev`는 먼저 끈다.
- 시드 썸네일은 `python3 scripts/generate-recipe-thumbnails.py --upload`로 따로 올린다.
- `--profile app` 없이 `docker compose up -d`를 하면 아래처럼 인프라만 뜬다.

비공개 체험 환경은 [demo 배포 문서](docs/demo-deployment.md)를 참고한다.

## 백엔드 로컬 실행

**필요한 것**: JDK 17, Docker

```bash
cp .env.example .env
docker compose up -d
cd backend && ./gradlew bootRun
```

- 기본 프로파일은 `local`이다. 프로파일은 `local`, `test`, `prod`로 나뉜다.
- Redis는 필수다. 없으면 기동 시 재료 자동완성 색인을 만들지 못해 앱이 뜨지 않고, 토큰·좋아요 카운트·Rate Limit·데모 세션도 Redis에 둔다. Refresh 토큰 Lua 스크립트가 여러 키를 함께 다루므로 Redis Cluster가 아닌 단일 노드(복제 포함)를 전제로 한다.
- Gradle 8.14는 JDK 17~24에서 실행된다. 기본 JDK가 그보다 높으면 `JAVA_HOME`을 17로 지정한다.
- 5432 포트를 이미 쓰고 있다면(로컬에 설치된 PostgreSQL 등) `.env`와 셸에서 `DB_PORT`를 다른 값(예: 5433)으로 바꾼다.

| 주소 | 설명 |
|---|---|
| http://localhost:8080/swagger-ui.html | API 문서 (local에서만 노출) |
| http://localhost:8080/actuator/health | 헬스체크 |
| http://localhost:8080/actuator/prometheus | 메트릭 |

## 로컬 모니터링

백엔드를 8080 포트로 실행한 상태에서 저장소 루트에서 아래 명령을 실행한다. 로컬 `bootRun`과 Compose의 `app` 프로파일 모두 호스트의 8080 포트를 사용한다.

```bash
docker compose --profile monitoring up -d prometheus grafana
```

- [Prometheus Targets](http://localhost:9090/targets)에서 `what-to-cook` 타깃이 `UP`인지 확인한다. Prometheus는 5초마다 백엔드의 `/actuator/prometheus`를 수집한다.
- [Grafana 대시보드](http://localhost:3000/d/wtc-local-monitoring)에 기본 로컬 계정 `admin` / `admin`으로 로그인한다. Prometheus 데이터 소스와 대시보드는 자동 등록된다.
- 대시보드는 API별 초당 요청 수와 p95/p99, 전체 API 5xx 비율, Hikari 커넥션 풀 사용·대기·최대 개수, 백엔드 프로세스 CPU를 표시한다. API 지표는 요청이 들어온 뒤 채워진다.
- 로컬 백엔드는 콘솔에 ECS JSON을 한 줄씩 출력한다. Compose로 실행 중이면 `docker compose logs --no-log-prefix backend`에서 확인할 수 있다.

[부하 테스트 1회차 PR #62](https://github.com/eunseobb/what-to-cook/pull/62)의 기존 인기 목록 시나리오로 수집을 검증할 수 있다. 해당 PR의 `scripts/load-test/k6/`를 사용할 수 있는 체크아웃에서 아래 명령을 실행한다. 이 시나리오는 더미 사용자 로그인이 필요 없다.

```bash
BASE_URL=http://localhost:8080 VUS=2 DURATION=20s k6 run scripts/load-test/k6/popular.js
```

대시보드에서 `GET /api/recipes` 처리량과 p95/p99가 표시되는지 확인한다. 이 짧은 실행은 지표 수집 확인용이다.

## 프론트엔드 로컬 실행

**필요한 것**: Node.js 20 이상

```bash
cd frontend
npm install
npm run dev        # http://localhost:5173
```

- API 주소는 `VITE_API_BASE_URL`로 바꾼다(`frontend/.env.example` 참고). 기본값은 `http://localhost:8080`이다.
- API 타입은 백엔드의 OpenAPI 스펙에서 생성한다. 백엔드를 띄운 뒤 `npm run gen:api`를 실행하면 `src/api/schema.d.ts`가 갱신된다. 다른 주소는 `API_DOCS_URL=<주소>/v3/api-docs npm run gen:api`로 지정한다.
- 인증 토큰은 쿠키가 아니라 `localStorage`에 두고 `Authorization: Bearer` 헤더로 보낸다(`src/api/client.ts`).

## 테스트

```bash
cd backend && ./gradlew test
```

통합 테스트는 Testcontainers로 PostgreSQL과 Redis를 띄운다. Docker가 없으면 통합 테스트는 건너뛴다.
