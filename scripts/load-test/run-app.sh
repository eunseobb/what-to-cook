#!/usr/bin/env bash
# 부하 테스트용으로 앱을 띄운다. local 프로파일에 아래만 환경변수로 덮어쓴다(앱 설정 파일은 건드리지 않는다).
# - DB·Redis: 실제 로컬 볼륨과 섞이지 않게 별도 포트의 일회용 컨테이너 (docs/performance/load-test-round1.md)
# - OpenAI: openai-stub.py로 돌린다 (실제 API 호출 없음)
# - SQL·바인딩 debug/trace 로그를 끈다 (로그 출력이 응답시간을 크게 왜곡한다)
# 먼저 cd backend && ./gradlew bootJar
set -euo pipefail
cd "$(dirname "$0")/../../backend"
JAR=$(ls build/libs/*-SNAPSHOT.jar | grep -v plain | head -1)
export SPRING_PROFILES_ACTIVE=local
export SERVER_PORT=${SERVER_PORT:-18080}
export DB_PORT=${DB_PORT:-15432}
export REDIS_PORT=${REDIS_PORT:-16379}
export OPENAI_API_KEY=stub-key
export SPRING_AI_OPENAI_BASE_URL=${OPENAI_STUB_URL:-http://localhost:18090}
export LOGGING_LEVEL_COM_WHATTOCOOK=info
export LOGGING_LEVEL_ORG_HIBERNATE_SQL=${LOGGING_LEVEL_ORG_HIBERNATE_SQL:-warn}  # 요청당 쿼리 수를 볼 때만 debug
export LOGGING_LEVEL_ORG_HIBERNATE_ORM_JDBC_BIND=warn
# shellcheck disable=SC2086
exec java ${JAVA_OPTS:--Xms1g -Xmx1g} -jar "$JAR"
