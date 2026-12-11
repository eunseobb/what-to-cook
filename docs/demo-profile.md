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
