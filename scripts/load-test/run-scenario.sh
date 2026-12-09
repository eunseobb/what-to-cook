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
mkdir -p "$DIR/results"
"$DIR/sample-metrics.sh" "$DIR/results/$LABEL.csv" > "$DIR/results/$LABEL-metrics.txt" &
SAMPLER=$!
trap 'kill -TERM $SAMPLER 2>/dev/null; wait $SAMPLER; cat "$DIR/results/$LABEL-metrics.txt"' EXIT
cd "$DIR/k6"
"${K6:-k6}" run --quiet -e RESULT="$DIR/results/$LABEL.json" "$@" "$NAME.js" | tee "$DIR/results/$LABEL.txt"
