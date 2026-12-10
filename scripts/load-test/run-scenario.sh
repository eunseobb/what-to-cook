#!/usr/bin/env bash
# 시나리오 하나를 지표 샘플링과 함께 돌린다. 결과는 scripts/load-test/results/<라벨>.{json,csv,txt}
# 사용: scripts/load-test/run-scenario.sh <search|detail|like|popular|ai> [라벨] [k6 -e 옵션...]
# 예:   scripts/load-test/run-scenario.sh ai ai-miss -e MODE=miss -e VUS=20
# k6 경로는 K6 환경변수로 바꿀 수 있다.
set -euo pipefail
DIR=$(cd "$(dirname "$0")" && pwd)
NAME=${1:?시나리오 이름}
LABEL=${2:-$NAME}
shift $(( $# >= 2 ? 2 : 1 ))
RESULT_DIR="$DIR/results"
mkdir -p "$RESULT_DIR"
CSV="$RESULT_DIR/$LABEL.csv"
METRICS="$RESULT_DIR/$LABEL-metrics.txt"
CONSOLE=$(mktemp)
"$DIR/sample-metrics.sh" "$CSV" --raw &
SAMPLER=$!
cleanup() {
  kill -TERM "$SAMPLER" 2>/dev/null || true
  wait "$SAMPLER" || true
  rm -f "$CONSOLE"
}
trap cleanup EXIT
cd "$DIR/k6"
"${K6:-k6}" run --quiet --console-output "$CONSOLE" -e RESOURCE_WINDOW=1 \
  -e RESULT="$RESULT_DIR/$LABEL.json" "$@" "$NAME.js" | tee "$RESULT_DIR/$LABEL.txt"
kill -TERM "$SAMPLER" 2>/dev/null || true
wait "$SAMPLER" || true
START=$(sed -nE 's/.*WTC_MAIN_START=([0-9]+).*/\1/p' "$CONSOLE")
END=$(sed -nE 's/.*WTC_MAIN_END=([0-9]+).*/\1/p' "$CONSOLE")
if [[ ! "$START" =~ ^[0-9]+$ || ! "$END" =~ ^[0-9]+$ || "$START" -ge "$END" ]]; then
  echo 'k6 부하 구간을 확인할 수 없습니다.' | tee "$METRICS" >&2
  exit 1
fi
{
  printf 'resource_window_start_ms=%s resource_window_end_ms=%s\n' "$START" "$END"
  "$DIR/sample-metrics.sh" "$CSV" --summarize "$START" "$END"
} | tee "$METRICS"
