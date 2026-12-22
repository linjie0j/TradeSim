#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
test "$(id -u)" = 0
systemctl is-active --quiet docker
docker compose version
install -d -m 700 "$TRADESIM_STATE_DIR" "$TRADESIM_BACKUP_DIR"
exec 9>"$TRADESIM_STATE_DIR/deploy.lock"
flock -n 9 || { echo 'Another deployment is running' >&2; exit 1; }
compose config --quiet
verify_images
test "$(stat -c %a "$DEPLOY_DIR/docker/mysql/conf.d/tradesim.cnf")" = 644 || {
    echo 'MySQL configuration must have mode 644' >&2
    exit 1
}
test -s "$TRADESIM_CONFIG_DIR/backend/spring.datasource.password"
test -s "$TRADESIM_CONFIG_DIR/backend/tradesim.jwt.secret"
compose up -d tradesim-mysql
deadline=$((SECONDS+240))
until mysql_admin -Nse 'SELECT 1' >/dev/null 2>&1; do
    test "$SECONDS" -lt "$deadline" || exit 1
    sleep 2
done
verify_schema
compose up -d --no-build --pull never
wait_healthy
"$SCRIPT_DIR/healthcheck.sh"
