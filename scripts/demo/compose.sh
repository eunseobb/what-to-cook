#!/bin/sh
set -eu

if [ "$#" -ne 1 ]; then
    echo "Usage: $0 {start|stop|restart|status}" >&2
    exit 2
fi

action=$1
repo_root=$(CDPATH='' cd -- "$(dirname -- "$0")/../.." && pwd)
env_file=${DEMO_ENV_FILE:-"$repo_root/.env.demo"}
if [ ! -r "$env_file" ]; then
    echo "Demo environment file is missing. See infra/demo/.env.example." >&2
    exit 2
fi

compose() {
    docker compose --project-directory "$repo_root" --env-file "$env_file" \
        -f "$repo_root/compose.demo.yml" -f "$repo_root/compose.demo.monitoring.yml" "$@"
}

case "$action" in
    start) compose up --detach --build --wait --wait-timeout 180 ;;
    stop) compose stop ;;
    restart)
        compose stop
        compose up --detach --wait --wait-timeout 180
        ;;
    status) compose ps ;;
    *)
        echo "Usage: $0 {start|stop|restart|status}" >&2
        exit 2
        ;;
esac
