#!/usr/bin/env bash
set -euo pipefail
umask 077
SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
DEPLOY_DIR=$(cd -- "$SCRIPT_DIR/.." && pwd)
ENV_FILE=${TRADESIM_ENV_FILE:-/etc/tradesim/compose.env}
test -r "$ENV_FILE" || { echo 'Protected Compose environment file is required' >&2; exit 1; }
test "$(stat -c %a "$ENV_FILE")" = 600 || { echo 'Environment file must have mode 600' >&2; exit 1; }
set -a
source "$ENV_FILE"
set +a
: "${TRADESIM_CONFIG_DIR:?}" "${TRADESIM_DATABASE:?}" "${TRADESIM_STATE_DIR:?}" "${TRADESIM_BACKUP_DIR:?}"
[[ "$TRADESIM_DATABASE" =~ ^[A-Za-z][A-Za-z0-9_]{0,63}$ ]] || exit 1
[[ "$TRADESIM_STATE_DIR" = /var/lib/tradesim* && "$TRADESIM_BACKUP_DIR" = /var/backups/tradesim* ]] || exit 1
compose() { docker compose --project-name tradesim --env-file "$ENV_FILE" -f "$DEPLOY_DIR/compose.yaml" "$@"; }
mysql_admin() { compose exec -T tradesim-mysql mysql --defaults-extra-file=/run/secrets/admin.cnf --batch --raw "$@"; }
wait_healthy() {
    local deadline=$((SECONDS+240)) service id state
    for service in tradesim-mysql tradesim-backend tradesim-nginx; do
        while :; do
            id=$(compose ps -aq "$service")
            state=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null || true)
            test "$state" = healthy && break
            if test "$SECONDS" -ge "$deadline" || test "$state" = exited || test "$state" = dead; then
                echo "Service failed readiness $service state=$state" >&2
                return 1
            fi
            sleep 2
        done
    done
}
verify_schema() {
    test "${SCHEMA_CONTRACT:-}" = tradesim-v0.10.0-21tables || { echo 'Unreviewed schema contract' >&2; return 1; }
    test "$(mysql_admin -Nse "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$TRADESIM_DATABASE' AND table_type='BASE TABLE'")" = 21
    test "$(mysql_admin -Nse "SELECT COUNT(*) FROM information_schema.table_constraints WHERE table_schema='$TRADESIM_DATABASE' AND constraint_type='CHECK' AND enforced<>'YES'")" = 0
    test "$(mysql_admin -Nse 'SELECT @@foreign_key_checks,@@unique_checks')" = $'1\t1'
}
verify_images() {
    local actual
    : "${BACKEND_IMAGE_ID:?}" "${FRONTEND_IMAGE_ID:?}"
    actual=$(docker image inspect -f '{{.Id}}' "$BACKEND_IMAGE")
    test "$actual" = "$BACKEND_IMAGE_ID"
    actual=$(docker image inspect -f '{{.Id}}' "$FRONTEND_IMAGE")
    test "$actual" = "$FRONTEND_IMAGE_ID"
    [[ "$MYSQL_IMAGE" = mysql:8.4.*@sha256:* ]] || return 1
    docker image inspect "$MYSQL_IMAGE" >/dev/null
}
