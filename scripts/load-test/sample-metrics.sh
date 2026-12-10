#!/usr/bin/env bash
# 부하 테스트 중 DB 커넥션·캐시·CPU를 CSV로 남긴다. 간격은 약 2~3초(docker stats가 1초 넘게 걸린다).
# kill(TERM)이나 Ctrl+C로 멈추면 요약을 출력한다.
# 사용: scripts/load-test/sample-metrics.sh results/search-metrics.csv
# - hikari_*: 앱 커넥션 풀 (/actuator/prometheus)
# - pg_active / pg_total: pg_stat_activity의 이 DB 연결 중 active 수 / 전체 수
# - redis_hits / redis_misses: Redis INFO keyspace_hits/misses 누적값 (요약에서 구간 차이로 적중률 계산)
# - app_cpu / pg_cpu: 앱 JVM 프로세스 %CPU (코어 1개 = 100), postgres 컨테이너 %CPU
set -uo pipefail
OUT=${1:?CSV 경로}
APP_URL=${APP_URL:-http://localhost:18080}
PG_CONTAINER=${PG_CONTAINER:-wtc-lt-postgres}
REDIS_CONTAINER=${REDIS_CONTAINER:-wtc-lt-redis}

summarize() {
  awk -F, -v start="${1:-0}" -v end="${2:-0}" 'NR > 1 && $2 != "" &&
      (end == 0 || ($1 * 1000 >= start && $11 * 1000 <= end)) {
      n++; act += $2; if ($2 > maxAct) maxAct = $2; if ($3 > maxPend) maxPend = $3; pool = $4
      if ($5 > maxPg) maxPg = $5; if (first == "") { h0 = $7; m0 = $8; first = 1 } h1 = $7; m1 = $8
      cpu += $9; if ($9 > maxCpu) maxCpu = $9; pgcpu += $10; if ($10 > maxPgCpu) maxPgCpu = $10 }
    END {
      if (n == 0) { print "샘플 없음"; exit }
      hits = h1 - h0; misses = m1 - m0
      printf "samples=%d hikari_active avg=%.1f max=%d pending max=%d pool_max=%d | pg_active max=%d\n", n, act / n, maxAct, maxPend, pool, maxPg
      printf "redis hits=%d misses=%d hit_rate=%s | app_cpu avg=%.0f%% max=%.0f%% | pg_cpu avg=%.0f%% max=%.0f%%\n", hits, misses,
        (hits + misses > 0 ? sprintf("%.1f%%", 100 * hits / (hits + misses)) : "n/a"), cpu / n, maxCpu, pgcpu / n, maxPgCpu
    }' "$OUT"
}
if [[ ${2:-} == --summarize ]]; then
  summarize "$3" "$4"
  exit
fi
if [[ ${2:-} == --raw ]]; then
  trap 'exit 0' INT TERM
else
  trap 'summarize; exit 0' INT TERM
fi
APP_PID=$(pgrep -f 'what-to-cook-.*SNAPSHOT.jar' | head -1)

echo "ts,hikari_active,hikari_pending,hikari_max,pg_active,pg_total,redis_hits,redis_misses,app_cpu,pg_cpu,end_ts" > "$OUT"
while true; do
  ts=$(date +%s)
  prom=$(curl -s "$APP_URL/actuator/prometheus")
  metric() { echo "$prom" | awk -v m="$1" 'index($0, m "{") == 1 { print int($NF); exit }'; }
  pg=$(docker exec "$PG_CONTAINER" psql -U whattocook -d whattocook -tAc \
    "SELECT count(*) FILTER (WHERE state = 'active') - 1 || ',' || count(*) FROM pg_stat_activity WHERE datname = 'whattocook'")
  redis=$(docker exec "$REDIS_CONTAINER" redis-cli INFO stats | tr -d '\r' | awk -F: '/^keyspace_hits/ { h = $2 } /^keyspace_misses/ { m = $2 } END { print h "," m }')
  app_cpu=$(ps -o %cpu= -p "$APP_PID" | tr -d ' ')
  pg_cpu=$(docker stats --no-stream --format '{{.CPUPerc}}' "$PG_CONTAINER" | tr -d '%')
  echo "$ts,$(metric hikaricp_connections_active),$(metric hikaricp_connections_pending),$(metric hikaricp_connections_max),$pg,$redis,$app_cpu,$pg_cpu,$(($(date +%s) + 1))" >> "$OUT"
  sleep 1
done
