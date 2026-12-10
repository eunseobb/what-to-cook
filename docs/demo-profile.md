# Demo 프로필

Spring 서버는 `SPRING_PROFILES_ACTIVE=demo`와 `DEMO_ENABLED=true`를 함께 설정해야 시작한다. `local`, `test`, `prod`와 함께 활성화하면 기동에 실패한다. 일반 환경은 기존 프로필을 사용한다.

| 설정 | demo 환경에 필요한 값 |
|---|---|
| `DEMO_DB_HOST`, `DEMO_DB_PORT`, `DEMO_DB_PASSWORD` | 전용 PostgreSQL 호스트와 비밀번호. 포트 기본값은 5432, 데이터베이스와 사용자는 각각 `whattocook_demo` |
| `DEMO_REDIS_HOST`, `DEMO_REDIS_PORT`, `DEMO_REDIS_PASSWORD` | 전용 Redis 호스트와 default 사용자 비밀번호. 포트 기본값은 6379 |
| `DEMO_STORAGE_ENDPOINT`, `DEMO_STORAGE_REGION` | 전용 S3 호환 스토리지 주소와 리전. 버킷은 `whattocook-demo-images` |
| `DEMO_STORAGE_ACCESS_KEY`, `DEMO_STORAGE_SECRET_KEY`, `DEMO_STORAGE_PUBLIC_BASE_URL` | 전용 버킷 자격 증명과 브라우저에서 접근할 이미지 기준 주소 |
| `DEMO_JWT_SECRET`, `DEMO_OPENAI_API_KEY` | demo 전용 JWT 서명 키와 OpenAI 프로젝트 키. 서명 키는 32바이트 이상 |
| `DEMO_CORS_ALLOWED_ORIGINS` | demo 프론트 주소 |

호스트와 자격 증명은 배포 시점에 주입한다. 운영 데이터를 가져오지 않고 저장소의 재료·레시피·가격 시드를 적재한다. Demo에서 일반 인증과 계정 정보 쓰기는 차단된다. Demo 인증 컨트롤러는 `@Profile("demo")`를 적용해야 한다.

프론트를 `npm run build -- --mode demo` 또는 Docker 빌드 인자 `VITE_MODE=demo`로 빌드하면 같은 origin의 `/api`를 사용한다. 배포 프록시는 `/api`를 demo 백엔드에 연결하고 내부 관리 포트(8081)를 분리한다.

## 테스트 세션

- 로그인은 `POST /api/auth/demo/login`과 UUID 형식의 `Idempotency-Key`를 사용한다. 발급에 성공한 요청 키는 DB에 보관한다. 재요청은 계정을 추가로 점유하지 않으며, 로그인에 실패한 경우 새 시도에서 키를 재사용할 수 있다.
- 일반 체험 API 호출은 유휴 만료(30분)를 연장한다. AI 결과 폴링, `POST /api/auth/demo/heartbeat` 및 `POST /api/auth/demo/refresh`는 점유를 확인하기만 한다. 어떤 요청도 최초 배정 후 2시간을 넘겨 연장하지 않는다. 로그아웃은 인증된 `POST /api/auth/demo/logout`을 사용한다.
- 반환되거나 만료된 슬롯은 `DemoAccountResetter`가 정리를 성공할 때까지 격리한다. 정리 실패는 재시도하고, Redis에서 점유 키가 사라져도 PostgreSQL의 슬롯 기록을 바탕으로 정리한다. 초기화 구현을 부팅하지 않으면 테스트 로그인은 503을 반환한다.
- 일반 체험 요청은 슬롯 DB 잠금을 커밋까지 유지한다. Demo 취향 이벤트는 같은 트랜잭션에서 반영한다. 비동기 AI 작업은 작업 생성 시점의 세션 ID로 결과 조회를 제한한다. 정규화된 재료 집합으로 만든 공용 AI 레시피는 기존 demo 전용 캐시 정책으로 재사용한다.

### 계정 반환과 이미지 업로드

반환되거나 만료된 계정은 PostgreSQL의 계정 행에 초기화 대기로 기록된다. 정리 작업이 같은 행을 잠근 상태에서 사용자 데이터를 삭제하고, Redis AI 요청 카운터를 지우고, demo 버킷의 `recipes/<userId>/` 경로에 있는 객체를 삭제한다. 실패하면 다음 주기에 다시 시도하며 그동안 계정을 배정하지 않는다.

공통 시드와 다른 계정의 독립 데이터는 보존한다. 삭제되는 레시피에 종속된 댓글·북마크·좋아요·신고는 함께 삭제한다. 보존되는 레시피의 답글은 삭제되는 부모 댓글에서 분리한다. 다른 계정이나 공통 데이터의 누적 신고로 결정된 숨김 상태는 유지한다. 이전 세션의 AI 작업 상태는 세션 UUID로 접근을 제한하고 기존 TTL이 지나면 삭제된다. 이전 세션의 비동기 작업은 계정 반환 이후 결과를 저장할 수 없다.

Demo 이미지 업로드는 API가 같은 출처의 일회용 PUT 주소를 반환한다. 서버에서 세션과 티켓을 검증한 뒤 demo 버킷에 저장하므로 로그아웃 시 티켓을 취소할 수 있다. 프록시는 PUT 주소를 API로 보내고 공개 이미지 읽기 경로에는 쓰기 권한을 주지 않는다. 스토리지 자격 증명에는 demo 버킷의 목록 조회, 업로드, 객체 삭제 권한이 필요하다. 이 버킷에는 객체 버전 관리나 삭제 방지 정책을 적용하지 않는다.
