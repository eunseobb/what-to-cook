# 비공개 demo 배포

배포용 체크아웃은 `deploy/demo`를 사용한다. Linux ARM64 게스트에 Docker Engine 28.0 이상과 Compose v2를 설치하고 게스트 내부 디스크에 저장소를 체크아웃한다. VM은 NAT 모드로 연결한다. 호스트 공유 디렉터리와 인바운드 포트 포워딩을 사용하지 않는다. [Docker 루프백 포트 게시](https://docs.docker.com/engine/network/port-publishing/)

## 시작과 종료

```sh
umask 077
cp infra/demo/.env.example .env.demo
```

`.env.demo`를 편집해 전용 DB·Redis 암호, S3 자격 증명, JWT 서명 키, OpenAI 프로젝트 키, Grafana 관리자 암호를 각각 설정한다. S3 자격 증명은 영문 숫자·밑줄·하이픈으로 구성하고 JWT 서명 키는 임의의 32바이트 이상을 쓴다. 로컬 확인에만 `DEMO_ORIGIN=http://127.0.0.1:8080`과 AI 호출을 하지 않는 테스트 값을 쓸 수 있다. 실제 체험 때는 `DEMO_ORIGIN`에 Access로 보호할 HTTPS 출처를 지정한다. 끝에 슬래시를 붙이지 않는다. 비밀값은 이 파일 또는 `DEMO_ENV_FILE`로 지정한 별도 권한 제한 파일에 보관한다.

```sh
scripts/demo/compose.sh start
scripts/demo/compose.sh status
scripts/demo/compose.sh restart
scripts/demo/compose.sh stop
```

시작은 demo 프로필로 프론트·백엔드를 빌드하고 DB·Redis·버킷 준비와 앱 기동을 기다린다. 종료와 재시작은 DB, Redis, 스토리지, Prometheus 및 Grafana 볼륨을 보존한다.

| 구성 | 접속 경로 |
|---|---|
| 프론트·`/api` | 게스트의 `127.0.0.1:8080` |
| 이미지 조회 | 프론트와 동일 출처의 `/demo-images/`. 객체 경로의 GET·HEAD만 지원 |
| Grafana | 관리자 로그인과 SSH 로컬 포워딩으로 게스트의 `127.0.0.1:3000` 사용 |
| PostgreSQL·Redis·스토리지·Actuator·Prometheus·수집기 | Docker 내부 네트워크 |

두 루프백 포트는 각각 `DEMO_HTTP_PORT`와 `DEMO_GRAFANA_PORT`로 바꿀 수 있다. 로컬에서 프론트 포트를 바꾸면 `DEMO_ORIGIN`도 함께 바꾼다. 백엔드는 이미지 업로드 티켓 PUT을 처리하고 S3에 저장한다. 프록시는 Access 토큰과 사용자 이메일 헤더를 애플리케이션에 전달하지 않는다. 지표와 보존 정책은 [demo 모니터링](demo-monitoring.md)을 참고한다.

## VM과 Cloudflare가 준비된 뒤

1. Zero Trust에 demo 호스트 전체를 보호하는 Self-hosted Access 애플리케이션을 만든다. 참가자 허용 목록을 설정하고 미승인 계정은 거부되는지 확인한다. [Cloudflare Access 애플리케이션 설정](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/self-hosted-public-app/)
2. 같은 게스트에서 실행할 Named Tunnel을 만들고 자격 증명을 권한이 제한된 게스트 경로에 둔다. [cloudflared 예제](../infra/demo/cloudflared.example.yml)에서 호스트명, 터널 UUID, 자격 증명 파일 경로, Access 팀 이름과 AUD를 채운다. 터널은 Access JWT를 검증한 뒤 프론트 루프백으로만 연결한다. [Cloudflare Tunnel 원본 설정](https://developers.cloudflare.com/tunnel/reference/origin-parameters/#access)
3. `cloudflared tunnel --config /etc/cloudflared/config.yml ingress validate`로 규칙을 확인하고 보호할 demo DNS를 터널에 연결한다. 애플리케이션에 허용 정책과 JWT 검증이 적용된 상태에서 커넥터를 시작한다.
4. 실제 도메인에서 허용된 계정의 로그인과 미승인·비로그인 사용자의 접근 차단을 확인한다. 허용된 계정도 `/actuator/prometheus`, `/grafana`, `/prometheus`에 접근할 수 없어야 한다. VM 재시작 뒤 API와 대시보드가 돌아오고 이전 메트릭이 남는지 확인한다. TCP 5432·6379·9000·8081·9090, Grafana 포트가 외부에서 열려 있지 않은지 확인한다.
