# Demo 모니터링

`compose.demo.monitoring.yml`을 `compose.demo.yml`과 함께 사용한다. 기존 로컬 Compose와 대시보드는 그대로 쓸 수 있다. Demo 오버레이는 기존 Prometheus·Grafana 이미지와 Grafana 데이터 소스 구성을 재사용한다.

```sh
docker compose --env-file <demo-env> -f compose.demo.yml -f compose.demo.monitoring.yml config --quiet
docker compose --env-file <demo-env> -f compose.demo.yml -f compose.demo.monitoring.yml up -d
```

## 관리자 접속

- `DEMO_GRAFANA_ADMIN_PASSWORD`에는 Grafana 전용 암호를 넣는다. 최초 시작 후 비밀번호 변경은 Grafana에서 한다. Grafana는 익명 접근과 사용자 가입을 비활성화한다.
- Grafana는 VM의 `127.0.0.1:3000`에만 게시한다. 포트가 겹치면 `DEMO_GRAFANA_PORT`를 지정한다. VM 관리자 SSH에서 `ssh -N -L 3000:127.0.0.1:3000 <vm-admin-host>`로 전달하고 브라우저의 `http://127.0.0.1:3000`에서 로그인한다.
- Prometheus의 백엔드 Actuator 수집 주소는 `backend:8081`이다. Prometheus, Actuator, Redis exporter 및 VM exporter 포트는 호스트에 게시하지 않는다. 서비스 프록시는 공개 요청을 백엔드 애플리케이션 포트로만 전달하고 관리 경로는 제외한다.
- Redis exporter에는 기존 demo Redis 비밀번호를 읽기 위한 컨테이너 환경 변수를 주입한다. VM exporter는 VM 커널에서 CPU·메모리·로드를 수집한다.

## 대시보드와 보존

Grafana에서 **What To Cook · Demo 모니터링**을 연다. API 처리량·오류율·p95/p99, Hikari, JVM과 VM, Redis, Spring AI 호출·토큰 사용량을 볼 수 있다. AI 토큰은 모델 응답에 사용량이 있을 때만 수집된다. 실패했거나 생성 기능을 호출하지 않은 기간에는 토큰 데이터가 없을 수 있다.

| 확인 항목 | Prometheus 지표 |
|---|---|
| 백엔드·VM·Redis 수집 | `up`, `redis_up`, `wtc_demo_snapshot_available` |
| 계정 점유·가용·초기화 대기 | `wtc_demo_accounts` |
| 계정 할당 실패 | `wtc_demo_allocation_failures_total` |
| 세션 만료·반환 | `wtc_demo_sessions_expired_total`, `wtc_demo_sessions_returned_total` |
| 세션 길이(배정~반환·만료, `end` 레이블) | `wtc_demo_session_duration_seconds_bucket` |
| 초기화 성공·실패 | `wtc_demo_resets_total` |
| AI 모델 호출·토큰 | `gen_ai_client_operation_seconds_count`, `gen_ai_client_token_usage_total` |

세션 길이는 계정 배정 시점부터 슬롯이 반환되거나 만료로 처리될 때까지의 시간이다. `end="expired"`는 마지막 활동 후 유휴 만료(30분)와 정리 주기가 더해진 값이므로 실제 체험 시간보다 길다. 계정 점유 시간으로 읽는다. 버킷은 120분(세션 상한) 뒤에도 150·180·240분까지 있다. 120분을 넘는 값은 스케줄러 지연이나 VM 중단으로 만료 정리가 늦어졌다는 뜻이고, 240분을 넘는 값만 `+Inf`에 들어간다.
계정 상태는 5초마다 확정된 PostgreSQL 상태를 집계한다. Redis 점유 키가 만료된 슬롯은 세션 정리 작업이 상태를 갱신할 때까지 점유 중으로 표시될 수 있다. DB 집계에 실패하거나 집계가 30초 넘게 갱신되지 않으면(스케줄러 지연 등) `wtc_demo_snapshot_available`이 0이고 계정 수가 비어 보인다. 계정 ID, 세션 ID, 토큰 및 개인 입력은 demo 지표 레이블과 오류 로그에서 제외한다.

Prometheus의 보존 한도는 14일 또는 3GB 중 먼저 도달하는 값이다. 시계열과 Grafana 상태는 각각 `demo-prometheus-data`와 `demo-grafana-data`에 보관한다. 컨테이너 재기동과 VM 재시작 이후에도 같은 볼륨을 연결한다.
